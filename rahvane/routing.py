import asyncio
import json
import logging
import math
from datetime import UTC, datetime
from email.utils import parsedate_to_datetime
from itertools import pairwise
from typing import Annotated, Literal, Protocol

import httpx
from pydantic import BaseModel, ConfigDict, Field, model_validator

from rahvane.comparison import Comparison, compare_routes
from rahvane.guidance import GuidancePreview, parse_guidance
from rahvane.provider_health import ProviderHealth, ProviderHealthResponse, Status
from rahvane.ranking import Ranking, rank_routes

logger = logging.getLogger(__name__)


class Point(BaseModel):
    model_config = ConfigDict(extra="forbid", allow_inf_nan=False)
    lat: float = Field(ge=-90, le=90, strict=True)
    lon: float = Field(ge=-180, le=180, strict=True)


class RouteRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    origin: Point
    destination: Point
    alternates: int = Field(default=1, ge=0, le=2, strict=True)
    compare_geometry: bool = Field(default=False, strict=True)
    include_guidance: bool = Field(default=False, strict=True)
    include_trip_receipts: bool = Field(default=False, strict=True)
    distance_penalty_s_per_km: float = Field(default=0, ge=0, le=300, strict=True)

    @model_validator(mode="after")
    def distinct_endpoints(self):
        if self.origin == self.destination:
            raise ValueError("Origin and destination must differ")
        return self


Longitude = Annotated[float, Field(ge=-180, le=180, strict=True)]
Latitude = Annotated[float, Field(ge=-90, le=90, strict=True)]
Coordinate = tuple[Longitude, Latitude]


class Route(BaseModel):
    model_config = ConfigDict(allow_inf_nan=False)
    provider: str
    distance_m: float = Field(gt=0, strict=True)
    duration_s: float = Field(gt=0, strict=True)
    geometry: list[Coordinate] = Field(min_length=2, max_length=100_000)
    received_at: datetime
    traffic_status: Literal["unknown"] = "unknown"
    restrictions_status: Literal["unknown"] = "unknown"
    guidance: GuidancePreview | None = None


class ProviderResult(BaseModel):
    provider: str
    status: Status
    latency_ms: float


class RouteResult(BaseModel):
    routes: list[Route]
    providers: list[ProviderResult]
    ranking: Ranking
    comparison: Comparison | None = None
    trip_receipts: list[str | None] | None = None


RejectionReason = Literal[
    "origin_snap", "destination_snap", "implausible_speed",
    "degenerate_geometry", "distance_below_shape",
]


class ProviderError(Exception):
    def __init__(
        self, status: Status, *, reason: RejectionReason | None = None, retry_after_s: float = 0
    ):
        self.status = status
        self.reason = reason
        self.retry_after_s = retry_after_s
        super().__init__(status)


def retry_after_seconds(value: str | None) -> float:
    if value is None:
        return 0
    try:
        if value.strip().isascii() and value.strip().isdigit():
            delay = float(value)
        else:
            date = parsedate_to_datetime(value)
            if date.tzinfo is None:
                return 0
            delay = (date - datetime.now(UTC)).total_seconds()
        return max(0, delay) if math.isfinite(delay) else 0
    except (ValueError, TypeError, OverflowError):
        return 0


class Provider(Protocol):
    name: str

    async def routes(self, request: RouteRequest) -> list[Route]: ...


def distance_m(a: Coordinate, b: Coordinate) -> float:
    lon1, lat1, lon2, lat2 = map(math.radians, (*a, *b))
    h = math.sin((lat2 - lat1) / 2) ** 2 + (
        math.cos(lat1) * math.cos(lat2) * math.sin((lon2 - lon1) / 2) ** 2
    )
    return 6_371_008.8 * 2 * math.asin(math.sqrt(min(1.0, h)))


def validate_route(route: Route, request: RouteRequest) -> None:
    origin = (request.origin.lon, request.origin.lat)
    destination = (request.destination.lon, request.destination.lat)
    # A generous snap limit catches mismatched endpoints, not road legality.
    snap_limit_m = 250
    if distance_m(origin, route.geometry[0]) > snap_limit_m:
        raise ProviderError("invalid_response", reason="origin_snap")
    if distance_m(destination, route.geometry[-1]) > snap_limit_m:
        raise ProviderError("invalid_response", reason="destination_snap")
    if route.distance_m / route.duration_s > 55:
        raise ProviderError("invalid_response", reason="implausible_speed")
    if len(set(route.geometry)) < 2:
        raise ProviderError("invalid_response", reason="degenerate_geometry")
    shape_length = sum(distance_m(a, b) for a, b in pairwise(route.geometry))
    # Allow for differences between engine distance and sampled geometry.
    if route.distance_m + max(20, shape_length * 0.05) < shape_length:
        raise ProviderError("invalid_response", reason="distance_below_shape")


class Valhalla:
    name = "valhalla"

    def __init__(
        self, client: httpx.AsyncClient, base_url: str, *, guidance_country: str | None = None
    ):
        if guidance_country not in (None, "IR"):
            raise ValueError("Unsupported guidance country")
        self.guidance_country = guidance_country
        self.client = client
        self.url = base_url.rstrip("/") + "/route"

    async def routes(self, request: RouteRequest) -> list[Route]:
        for attempt in range(2):
            try:
                return await self._routes_once(request)
            except ProviderError as exc:
                # A connect timeout precedes sending the request. Do not retry
                # TLS errors, read timeouts, HTTP errors or commercial adapters.
                if attempt or not isinstance(exc.__cause__, httpx.ConnectTimeout):
                    raise
                await asyncio.sleep(0.1 * 2**attempt)
        raise AssertionError("unreachable")

    async def _routes_once(self, request: RouteRequest) -> list[Route]:
        include_guidance = request.include_guidance and self.guidance_country == "IR"
        try:
            async with self.client.stream(
                "POST",
                self.url,
                follow_redirects=False,
                json={
                    "locations": [request.origin.model_dump(), request.destination.model_dump()],
                    "costing": "auto",
                    "units": "kilometers",
                    "format": "osrm",
                    "shape_format": "geojson",
                    "alternates": request.alternates,
                    "steps": include_guidance,
                },
            ) as response:
                if response.status_code == 429:
                    raise ProviderError(
                        "rate_limited",
                        retry_after_s=retry_after_seconds(response.headers.get("Retry-After")),
                    )
                if response.status_code >= 500:
                    raise ProviderError(
                        "unavailable",
                        retry_after_s=retry_after_seconds(response.headers.get("Retry-After")),
                    )
                if response.status_code not in (200, 400):
                    raise ProviderError("unavailable")
                body = bytearray()
                async for chunk in response.aiter_bytes():
                    body.extend(chunk)
                    if len(body) > 8_000_000:
                        raise ProviderError("invalid_response")
                data = json.loads(body)
            if data.get("code") in ("NoRoute", "NoSegment"):
                raise ProviderError("no_route")
            if response.status_code != 200 or data["code"] != "Ok":
                raise ProviderError("invalid_response")
            candidates = data["routes"]
            if not isinstance(candidates, list) or not 1 <= len(candidates) <= 3:
                raise ProviderError("invalid_response")
            routes = []
            received_at = datetime.now(UTC)
            for item in candidates:
                geometry = item["geometry"]
                if geometry["type"] != "LineString":
                    raise ProviderError("invalid_response")
                route = Route(
                    provider=self.name,
                    duration_s=item["duration"],
                    distance_m=item["distance"],
                    geometry=geometry["coordinates"],
                    received_at=received_at,
                )
                validate_route(route, request)
                if include_guidance:
                    try:
                        preview = parse_guidance(item)
                        if (
                            distance_m(preview.steps[0].location, route.geometry[0]) <= 20
                            and distance_m(preview.steps[-1].location, route.geometry[-1]) <= 20
                        ):
                            route.guidance = preview
                    except (ValueError, KeyError, TypeError, AttributeError):
                        # A missing or malformed preview must not invent instructions.
                        pass
                routes.append(route)
            return routes
        except httpx.TimeoutException as exc:
            raise ProviderError("timeout") from exc
        except httpx.RequestError as exc:
            raise ProviderError("unavailable") from exc
        except (ValueError, KeyError, TypeError, AttributeError) as exc:
            raise ProviderError("invalid_response") from exc


class Router:
    def __init__(self, providers: list[Provider], deadline_s: float = 5, concurrency: int = 8):
        if (type(deadline_s) not in (int, float)
                or not math.isfinite(deadline_s) or deadline_s <= 0):
            raise ValueError("Provider deadline must be positive and finite")
        if type(concurrency) is not int or concurrency < 1:
            raise ValueError("Provider concurrency must be a positive integer")
        configured = tuple(providers)
        names = [provider.name for provider in configured]
        if any(not isinstance(name, str) or not name.strip() for name in names):
            raise ValueError("Provider names must be nonempty strings")
        if len(set(names)) != len(names):
            raise ValueError("Provider names must be unique")
        self.providers = configured
        self.deadline_s = deadline_s
        self.slots = asyncio.Semaphore(concurrency)
        self.health = {name: ProviderHealth() for name in names}

    def provider_health(self) -> ProviderHealthResponse:
        now = asyncio.get_running_loop().time()
        return ProviderHealthResponse(providers=[
            self.health[provider.name].snapshot(provider.name, now)
            for provider in self.providers
        ])

    async def route(self, request: RouteRequest) -> RouteResult:
        async def fetch(provider: Provider):
            start = asyncio.get_running_loop().time()
            routes: list[Route] = []
            status: Status = "ok"
            health = self.health[provider.name]
            ticket = None
            retry_after_s = 0
            outcome: Status | None = None
            try:
                async with asyncio.timeout(self.deadline_s):
                    async with self.slots:
                        ticket = health.acquire(asyncio.get_running_loop().time())
                        if ticket is None:
                            raise ProviderError("unavailable")
                        candidates = await provider.routes(request)
                        if not isinstance(candidates, list) or len(candidates) > 3:
                            raise ProviderError("invalid_response")
                        for candidate in candidates:
                            if not isinstance(candidate, Route) or candidate.provider != provider.name:
                                raise ProviderError("invalid_response")
                            validate_route(candidate, request)
                        routes = candidates
                if not routes:
                    status = "no_route"
                outcome = status
            except TimeoutError:
                outcome = status = "timeout"
            except ProviderError as exc:
                outcome = status = exc.status
                retry_after_s = exc.retry_after_s
            # A provider is a failure boundary; cancellation still propagates.
            except Exception as exc:  # noqa: BLE001
                # Do not log upstream bodies or user coordinates.
                logger.error("Routing provider %s failed (%s)", provider.name, type(exc).__name__)
                outcome = status = "unavailable"
            finally:
                if ticket is not None:
                    health.finish(
                        ticket, outcome, asyncio.get_running_loop().time(), retry_after_s
                    )
            elapsed = asyncio.get_running_loop().time() - start
            return routes, ProviderResult(
                provider=provider.name, status=status, latency_ms=elapsed * 1000
            )

        results = await asyncio.gather(*(fetch(provider) for provider in self.providers))
        routes = [route for candidates, _ in results for route in candidates]
        return RouteResult(
            routes=routes,
            ranking=rank_routes(routes, request.distance_penalty_s_per_km),
            comparison=compare_routes(routes) if request.compare_geometry else None,
            providers=[result for _, result in results],
        )
