import os
import secrets
from contextlib import asynccontextmanager
from typing import Annotated

import httpx
from fastapi import Depends, FastAPI, HTTPException, Request
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer

from rahvane.places import PlaceIndex, PlaceQuery, PlaceResult
from rahvane.routing import Router, RouteRequest, RouteResult, Valhalla


def create_app(
    *, token: str | None = None, valhalla_url: str | None = None, places_path: str | None = None
) -> FastAPI:
    @asynccontextmanager
    async def lifespan(app: FastAPI):
        async with httpx.AsyncClient(
            timeout=httpx.Timeout(4, connect=2),
            limits=httpx.Limits(max_connections=8, max_keepalive_connections=8),
            follow_redirects=False,
            trust_env=False,
        ) as client:
            providers = [Valhalla(client, valhalla_url)] if valhalla_url else []
            app.state.router = Router(providers)
            app.state.places = PlaceIndex.load(places_path) if places_path else None
            yield

    app = FastAPI(title="Rahvane", lifespan=lifespan)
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

    @app.post("/v1/routes", response_model=RouteResult, dependencies=[Depends(authorize)])
    async def routes(body: RouteRequest, request: Request):
        result = await request.app.state.router.route(body)
        if not result.routes:
            raise HTTPException(503, detail=result.model_dump(mode="json"))
        return result

    @app.post("/v1/places/search", response_model=PlaceResult, dependencies=[Depends(authorize)])
    async def search_places(body: PlaceQuery, request: Request):
        index = request.app.state.places
        if index is None:
            raise HTTPException(503, "Place index is not configured")
        return PlaceResult(places=index.search(body.query, body.limit))

    return app


app = create_app(
    token=os.getenv("RAHVANE_ACCESS_TOKEN"),
    valhalla_url=os.getenv("VALHALLA_URL"),
    places_path=os.getenv("RAHVANE_PLACES_PATH"),
)
