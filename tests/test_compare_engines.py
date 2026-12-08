import asyncio

import httpx
import pytest

from rahvane.routing import RouteRequest
from scripts.compare_engines import ENDPOINTS, request_route

REQUEST = RouteRequest(origin={"lat": 36.84, "lon": 54.43},
                       destination={"lat": 36.85, "lon": 54.44})
GEOMETRY = {"type": "LineString", "coordinates": [[54.43, 36.84], [54.44, 36.85]]}


@pytest.mark.parametrize("engine", ENDPOINTS)
def test_normalized_first_candidate(engine):
    def handle(request):
        if engine == "graphhopper":
            assert request.url.params.get_list("point") == ["36.84,54.43", "36.85,54.44"]
            payload = {"paths": [{"distance": 1500, "time": 120000, "points": GEOMETRY}]}
        else:
            assert request.url.path == (
                "/route" if engine == "valhalla"
                else "/route/v1/driving/54.43,36.84;54.44,36.85"
            )
            payload = {"code": "Ok", "routes": [
                {"distance": 1500, "duration": 120, "geometry": GEOMETRY}
            ]}
        return httpx.Response(200, json=payload)

    async def run():
        async with httpx.AsyncClient(base_url=ENDPOINTS[engine],
                                     transport=httpx.MockTransport(handle)) as client:
            return await request_route(client, engine, REQUEST)

    route = asyncio.run(run())
    assert route.provider == engine
    assert route.distance_m == 1500
    assert route.duration_s == 120
    assert route.geometry == [(54.43, 36.84), (54.44, 36.85)]


def test_reject_remote_host_before_request():
    async def run():
        async with httpx.AsyncClient(base_url="https://example.com") as client:
            await request_route(client, "osrm", REQUEST)

    with pytest.raises(ValueError, match="loopback"):
        asyncio.run(run())
