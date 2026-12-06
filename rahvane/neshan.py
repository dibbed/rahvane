import json
from datetime import UTC, datetime

import httpx

from rahvane.routing import Coordinate, ProviderError, Route, RouteRequest, validate_route

DIRECTIONS_URL = "https://api.neshan.org/v4/direction"
MAX_RESPONSE_BYTES = 8_000_000
MAX_POLYLINE_POINTS = 100_000


def decode_polyline(encoded: str, precision: int = 5) -> list[Coordinate]:
    if not isinstance(encoded, str) or not encoded or precision not in (5, 6):
        raise ValueError("Invalid polyline or precision")

    offset = 0

    def read_delta() -> int:
        nonlocal offset
        value = 0
        shift = 0
        while offset < len(encoded):
            byte = ord(encoded[offset]) - 63
            offset += 1
            if not 0 <= byte <= 63 or shift > 30:
                raise ValueError("Invalid polyline delta")
            value |= (byte & 31) << shift
            if byte < 32:
                return ~(value >> 1) if value & 1 else value >> 1
            shift += 5
        raise ValueError("Truncated polyline")

    scale = 10**precision
    lat = lon = 0
    points = []
    while offset < len(encoded):
        lat += read_delta()
        lon += read_delta()
        if not (-90 * scale <= lat <= 90 * scale and -180 * scale <= lon <= 180 * scale):
            raise ValueError("Polyline coordinates outside valid range")
        points.append((lon / scale, lat / scale))
        if len(points) > MAX_POLYLINE_POINTS:
            raise ValueError("Polyline exceeds point limit")
    if len(points) < 2:
        raise ValueError("Polyline must contain at least two points")
    return points


def parse_directions(data: dict, request: RouteRequest, received_at: datetime) -> list[Route]:
    if received_at.utcoffset() is None:
        raise ValueError("Receipt time must include a timezone")
    try:
        candidates = data["routes"]
        if not isinstance(candidates, list):
            raise ProviderError("invalid_response")
        if not candidates:
            raise ProviderError("no_route")
        routes = []
        # Neshan accepts a boolean alternative flag, not an exact route count.
        for candidate in candidates[: request.alternates + 1]:
            legs = candidate["legs"]
            if not isinstance(legs, list) or len(legs) != 1:
                raise ProviderError("invalid_response")
            route = Route(
                provider="neshan",
                duration_s=legs[0]["duration"]["value"],
                distance_m=legs[0]["distance"]["value"],
                geometry=decode_polyline(candidate["overview_polyline"]["points"]),
                received_at=received_at,
            )
            validate_route(route, request)
            routes.append(route)
        return routes
    except (ValueError, KeyError, TypeError, AttributeError) as exc:
        raise ProviderError("invalid_response") from exc


class Neshan:
    """Contract-tested adapter; not registered with the application."""

    name = "neshan"

    def __init__(self, client: httpx.AsyncClient, api_key: str):
        if not api_key or not api_key.strip():
            raise ValueError("A Neshan service key is required")
        self.client = client
        self.api_key = api_key

    async def routes(self, request: RouteRequest) -> list[Route]:
        try:
            async with self.client.stream(
                "GET",
                DIRECTIONS_URL,
                headers={"Api-Key": self.api_key},
                params={
                    "type": "car",
                    "origin": f"{request.origin.lat},{request.origin.lon}",
                    "destination": f"{request.destination.lat},{request.destination.lon}",
                    "alternative": request.alternates > 0,
                    "avoidTrafficZone": False,
                    "avoidOddEvenZone": False,
                },
                follow_redirects=False,
            ) as response:
                if response.status_code in (429, 481, 482):
                    raise ProviderError("rate_limited")
                if response.status_code in (400, 470):
                    raise ProviderError("invalid_response")
                if response.status_code != 200:
                    raise ProviderError("unavailable")
                body = bytearray()
                async for chunk in response.aiter_bytes():
                    body.extend(chunk)
                    if len(body) > MAX_RESPONSE_BYTES:
                        raise ProviderError("invalid_response")
                data = json.loads(body)

            return parse_directions(data, request, datetime.now(UTC))
        except httpx.TimeoutException as exc:
            raise ProviderError("timeout") from exc
        except httpx.RequestError as exc:
            raise ProviderError("unavailable") from exc
        except (ValueError, KeyError, TypeError, AttributeError) as exc:
            raise ProviderError("invalid_response") from exc
