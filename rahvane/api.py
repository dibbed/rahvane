import asyncio
import json
import os
import secrets
from contextlib import asynccontextmanager
from datetime import UTC, datetime
from pathlib import Path
from time import monotonic
from typing import Annotated

import httpx
from fastapi import Depends, FastAPI, Header, HTTPException, Request, Response
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer

from rahvane.evaluation import Observation
from rahvane.limits import ApiLimits
from rahvane.map_matching import MatchRequest, MatchResult, match_trace
from rahvane.places import PlaceIndex, PlaceQuery, PlaceResult
from rahvane.provider_health import ProviderHealthResponse
from rahvane.routing import Router, RouteRequest, RouteResult, Valhalla
from rahvane.trips import Completion, PredictionReceipts, StartTrip, TripHandle, TripStore

MAX_ROAD_BYTES = 8_000_000
MAX_ROAD_FEATURES = 100_000
MAX_ROAD_VERTICES = 250_000


def load_roads(path: str) -> bytes:
    with Path(path).open("rb") as file:
        body = file.read(MAX_ROAD_BYTES + 1)
    if len(body) > MAX_ROAD_BYTES:
        raise ValueError("Local road map exceeds size limit")
    data = json.loads(body)
    if not isinstance(data, dict) or data.get("type") != "FeatureCollection":
        raise ValueError("Expected a GeoJSON feature collection")
    features = data.get("features")
    if not isinstance(features, list) or not features:
        raise ValueError("Empty road map")
    if len(features) > MAX_ROAD_FEATURES:
        raise ValueError("Local road map exceeds feature limit")
    vertices = 0
    for item in features:
        if not isinstance(item, dict) or item.get("type") != "Feature":
            raise ValueError("Invalid road feature")
        geometry = item.get("geometry")
        if not isinstance(geometry, dict) or geometry.get("type") != "LineString":
            raise ValueError("Expected road linework")
        line = geometry.get("coordinates")
        if not isinstance(line, list) or len(line) < 2:
            raise ValueError("Expected a road line with at least two positions")
        vertices += len(line)
        if vertices > MAX_ROAD_VERTICES:
            raise ValueError("Local road map exceeds vertex limit")
        for position in line:
            if not isinstance(position, list) or len(position) != 2:
                raise ValueError("Expected longitude and latitude")
            lon, lat = position
            if (type(lon) not in (int, float) or not -180 <= lon <= 180
                    or type(lat) not in (int, float) or not -90 <= lat <= 90):
                raise ValueError("Invalid road coordinates")
    return body


async def valhalla_available(client: httpx.AsyncClient, url: str) -> bool:
    body = bytearray()
    try:
        async with asyncio.timeout(1), client.stream("GET", url) as response:
            if response.status_code != 200:
                return False
            async for chunk in response.aiter_bytes(chunk_size=8193):
                if len(body) + len(chunk) > 8192:
                    return False
                body.extend(chunk)
        status = json.loads(body)
    except (TimeoutError, httpx.HTTPError, ValueError):
        return False

    if not isinstance(status, dict):
        return False
    version = status.get("version")
    modified = status.get("tileset_last_modified")
    return isinstance(version, str) and bool(version.strip()) and type(modified) is int and modified > 0


def create_app(
    *, token: str | None = None, valhalla_url: str | None = None,
    places_path: str | None = None, trips_path: str | None = None,
    max_body_bytes: int = 16_384, requests_per_minute: int = 120, max_inflight_requests: int = 32,
    roads_path: str | None = None, guidance_country: str | None = None,
    enable_map_matching: bool = False
) -> FastAPI:
    @asynccontextmanager
    async def lifespan(app: FastAPI):
        async with httpx.AsyncClient(
            timeout=httpx.Timeout(4, connect=2),
            limits=httpx.Limits(max_connections=8, max_keepalive_connections=8),
            follow_redirects=False,
            trust_env=False,
        ) as client:
            providers = [Valhalla(client, valhalla_url, guidance_country=guidance_country)] if valhalla_url else []
            app.state.router = Router(providers)
            app.state.valhalla_client = client
            app.state.readiness_probe = asyncio.Lock()
            app.state.places = PlaceIndex.load(places_path) if places_path else None
            app.state.trips = TripStore(Path(trips_path)) if trips_path else None
            app.state.receipts = PredictionReceipts() if trips_path else None
            app.state.roads = load_roads(roads_path) if roads_path else None
            yield

    app = FastAPI(title="Rahvane", lifespan=lifespan)
    app.add_middleware(
        ApiLimits, max_body_bytes=max_body_bytes, requests_per_minute=requests_per_minute,
        max_inflight_requests=max_inflight_requests,
    )

    @app.exception_handler(RequestValidationError)
    async def invalid_request(_request: Request, _exc: RequestValidationError):
        return JSONResponse({"detail": "Invalid request"}, status_code=422)

    bearer = HTTPBearer(auto_error=False)

    def authorize(credentials: Annotated[HTTPAuthorizationCredentials | None, Depends(bearer)]):
        if not token:
            raise HTTPException(503, "Route access is not configured")
        if not credentials or not secrets.compare_digest(
            credentials.credentials.encode(), token.encode()
        ):
            raise HTTPException(401, "Invalid access token", headers={"WWW-Authenticate": "Bearer"})

    @app.get("/health")
    async def health():
        return {"status": "ok"}

    @app.get("/ready", include_in_schema=False)
    async def ready(request: Request):
        available = False
        probe = request.app.state.readiness_probe
        if valhalla_url and not probe.locked():
            async with probe:
                available = await valhalla_available(
                    request.app.state.valhalla_client, valhalla_url.rstrip("/") + "/status"
                )
        return JSONResponse(
            {"status": "ready" if available else "not ready"},
            status_code=200 if available else 503,
            headers={"Cache-Control": "no-store"},
        )

    @app.get(
        "/v1/providers/health", response_model=ProviderHealthResponse,
        dependencies=[Depends(authorize)],
    )
    async def provider_health(request: Request):
        return request.app.state.router.provider_health()

    @app.post("/v1/routes", response_model=RouteResult, dependencies=[Depends(authorize)])
    async def routes(body: RouteRequest, request: Request, response: Response):
        result = await request.app.state.router.route(body)
        if not result.routes:
            raise HTTPException(503, detail=result.model_dump(mode="json"))
        response.headers["Cache-Control"] = "no-store"
        receipts = request.app.state.receipts
        if body.include_trip_receipts and receipts is not None:
            result.trip_receipts = [
                receipts.issue(route.provider, route.duration_s, monotonic())
                if route.provider == "valhalla" and route.duration_s <= 604800 else None
                for route in result.routes
            ]
        return result

    @app.post("/v1/match", response_model=MatchResult, dependencies=[Depends(authorize)])
    async def match(body: MatchRequest, request: Request):
        if not enable_map_matching or not valhalla_url:
            raise HTTPException(503, "Map matching is not enabled")
        try:
            async with asyncio.timeout(5), request.app.state.router.slots:
                return await match_trace(request.app.state.valhalla_client, valhalla_url, body)
        except (TimeoutError, httpx.HTTPError, ValueError) as exc:
            raise HTTPException(503, "Map matching unavailable") from exc

    @app.post("/v1/places/search", response_model=PlaceResult, dependencies=[Depends(authorize)])
    async def search_places(body: PlaceQuery, request: Request):
        index = request.app.state.places
        if index is None:
            raise HTTPException(503, "Place index is not configured")
        return PlaceResult(places=index.search(body.query, body.limit, near=body.near))

    @app.get("/v1/places/index", dependencies=[Depends(authorize)])
    async def place_snapshot(request: Request):
        index = request.app.state.places
        if index is None or index.snapshot is None:
            raise HTTPException(503, "Offline place index is not available")
        return Response(index.snapshot, media_type="application/json")

    @app.get("/v1/map/roads", dependencies=[Depends(authorize)])
    async def map_roads(request: Request):
        if request.app.state.roads is None:
            raise HTTPException(503, "Local road map is not configured")
        return Response(request.app.state.roads, media_type="application/geo+json")

    def trip_store(request: Request) -> TripStore:
        if request.app.state.trips is None:
            raise HTTPException(503, "Trip recording is not enabled")
        return request.app.state.trips

    @app.post("/v1/trips", status_code=201, response_model=TripHandle,
              dependencies=[Depends(authorize)])
    def start_trip(body: StartTrip, request: Request, response: Response):
        response.headers["Cache-Control"] = "no-store"
        try:
            store = trip_store(request)
            source = "client_reported"
            if body.prediction_receipt is not None:
                if not request.app.state.receipts.consume(
                    body.prediction_receipt, body.provider, body.predicted_s, monotonic()
                ):
                    raise HTTPException(409, "Prediction receipt unavailable or inconsistent")
                source = "server_issued"
            return store.start(body, datetime.now(UTC), prediction_source=source)
        except OverflowError as exc:
            raise HTTPException(503, "Trip storage limit reached") from exc

    @app.post("/v1/trips/{trip_id}/complete", response_model=Observation | None,
              dependencies=[Depends(authorize)])
    def complete_trip(
        trip_id: str, body: Completion, request: Request, response: Response,
        trip_token: Annotated[str, Header(alias="X-Trip-Token", max_length=128)],
    ):
        response.headers["Cache-Control"] = "no-store"
        try:
            return trip_store(request).complete(trip_id, trip_token, body, datetime.now(UTC))
        except KeyError as exc:
            raise HTTPException(404, "Trip not found") from exc
        except ValueError as exc:
            raise HTTPException(409, "Trip cannot be completed") from exc

    @app.delete("/v1/trips/{trip_id}", status_code=204, dependencies=[Depends(authorize)])
    def delete_trip(
        trip_id: str, request: Request,
        trip_token: Annotated[str, Header(alias="X-Trip-Token", max_length=128)],
    ):
        try:
            trip_store(request).delete(trip_id, trip_token, datetime.now(UTC))
        except KeyError as exc:
            raise HTTPException(404, "Trip not found") from exc

    return app


app = create_app(
    token=os.getenv("RAHVANE_ACCESS_TOKEN"),
    valhalla_url=os.getenv("VALHALLA_URL"),
    places_path=os.getenv("RAHVANE_PLACES_PATH"),
    trips_path=os.getenv("RAHVANE_TRIPS_PATH"),
    roads_path=os.getenv("RAHVANE_ROADS_PATH"),
    guidance_country=os.getenv("RAHVANE_GUIDANCE_COUNTRY") or None,
    enable_map_matching=os.getenv("RAHVANE_ENABLE_MAP_MATCHING") == "1",
)
