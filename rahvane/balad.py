import asyncio
import json
from typing import Literal

import httpx
from pydantic import BaseModel, ConfigDict, Field, field_validator

from rahvane.places import PlaceQuery, normalize_name
from rahvane.routing import Point, ProviderError

SEARCH_URL = "https://search.services.balad.ir/v5/service/"
MAX_RESPONSE_BYTES = 1_000_000


class BaladPlace(BaseModel):
    model_config = ConfigDict(frozen=True)
    name: str = Field(min_length=1, max_length=200, strict=True)
    point: Point
    provider_id: str | None = Field(default=None, max_length=200, strict=True)
    kind: str | None = Field(default=None, max_length=64, strict=True)
    subtitle: str | None = Field(default=None, max_length=500, strict=True)

    @field_validator("name")
    @classmethod
    def valid_name(cls, value: str) -> str:
        if not normalize_name(value):
            raise ValueError("Empty name")
        return value


class BaladSearchResult(BaseModel):
    source: Literal["balad"] = "balad"
    places: list[BaladPlace]
    skipped_count: int


def parse_search(data: object, limit: int) -> BaladSearchResult:
    if not isinstance(data, dict) or not isinstance(data.get("results"), list):
        raise ProviderError("invalid_response")
    places = []
    skipped = 0
    for item in data["results"][:limit]:
        try:
            if not isinstance(item, dict):
                raise TypeError("Invalid candidate")
            point = item["center_point"]
            places.append(BaladPlace(
                name=item["maintext"],
                point=Point(lat=point["lat"], lon=point["lng"]),
                provider_id=item.get("id"),
                kind=item.get("type"),
                subtitle=item.get("subtitle"),
            ))
        except (ValueError, KeyError, TypeError):
            # Candidates without usable names or points cannot be selected on a map.
            skipped += 1
    return BaladSearchResult(places=places, skipped_count=skipped)


class BaladSearch:
    """Official place search contract; not registered with the application."""

    def __init__(self, client: httpx.AsyncClient, api_key: str):
        if not api_key or not api_key.strip():
            raise ValueError("A Balad server key is required")
        self.client = client
        self.api_key = api_key

    async def search(self, query: str, *, camera: Point, limit: int = 8) -> BaladSearchResult:
        request = PlaceQuery(query=query, limit=limit, near=camera)
        if request.near is None:
            raise ValueError("A target map center is required")
        try:
            async with asyncio.timeout(5), self.client.stream(
                "GET", SEARCH_URL,
                headers={"Authorization": f"Bearer {self.api_key}"},
                params={
                    "text": request.query,
                    "camera": f"{request.near.lon},{request.near.lat}",
                    "limit": request.limit,
                },
                timeout=httpx.Timeout(4, connect=2),
                follow_redirects=False,
            ) as response:
                if response.status_code == 429:
                    raise ProviderError("rate_limited")
                if response.status_code == 400:
                    raise ProviderError("invalid_response")
                if response.status_code != 200:
                    raise ProviderError("unavailable")
                body = bytearray()
                async for chunk in response.aiter_bytes(chunk_size=65_536):
                    if len(body) + len(chunk) > MAX_RESPONSE_BYTES:
                        raise ProviderError("invalid_response")
                    body.extend(chunk)
            return parse_search(json.loads(body), request.limit)
        except (TimeoutError, httpx.TimeoutException) as exc:
            raise ProviderError("timeout") from exc
        except httpx.RequestError as exc:
            raise ProviderError("unavailable") from exc
        except ValueError as exc:
            raise ProviderError("invalid_response") from exc
