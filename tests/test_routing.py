import asyncio
import json

import httpx
import pytest
from pydantic import ValidationError

from rahvane.api import create_app
from rahvane.routing import Point, Router, RouteRequest, Valhalla

ORIGIN = {"lat": 36.84, "lon": 54.43}
DESTINATION = {"lat": 36.85, "lon": 54.44}
REQUEST = {"origin": ORIGIN, "destination": DESTINATION}
GEOMETRY = [[54.43, 36.84], [54.44, 36.85]]


def response(duration=180, geometry=None):
    return {
        "code": "Ok",
        "routes": [
            {
                "duration": duration,
                "distance": 1700,
                "geometry": {
                    "type": "LineString",
                    "coordinates": (GEOMETRY if geometry is None else geometry),
                },
            }
        ],
    }


def test_point_rejects_bad_coordinates():
    with pytest.raises(ValidationError):
        Point(lat=91, lon=54)


def test_valhalla_normalizes_osrm_format():
    async def run():
        def handle(request):
            assert request.url.path == "/route"
            body = json.loads(request.content)
            assert body["format"] == "osrm"
            assert body["shape_format"] == "geojson"
            assert body["locations"][0] == ORIGIN
            return httpx.Response(200, json=response())

        async with httpx.AsyncClient(transport=httpx.MockTransport(handle)) as client:
            provider = Valhalla(client, "http://localhost:8002")
            routes = await provider.routes(RouteRequest(**REQUEST))
            assert routes[0].distance_m == 1700
            assert routes[0].duration_s == 180
            assert routes[0].geometry[0] == (54.43, 36.84)

    asyncio.run(run())


@pytest.mark.parametrize(
    "duration,geometry",
    [
        (0, GEOMETRY),
        (-1, GEOMETRY),
        (180, [[36.84, 54.43], [36.85, 54.44]]),
        (180, [[54.43, 36.84]]),
        (180, [[54.43, 36.84], [190, 36.85]]),
    ],
)
def test_bad_routes_are_rejected(duration, geometry):
    async def run():
        async with httpx.AsyncClient(
            transport=httpx.MockTransport(
                lambda _: httpx.Response(200, json=response(duration, geometry))
            )
        ) as client:
            result = await Router([Valhalla(client, "http://localhost:8002")]).route(
                RouteRequest(**REQUEST)
            )
            assert not result.routes
            assert result.providers[0].status == "invalid_response"

    asyncio.run(run())


@pytest.mark.parametrize("status", [429, 500])
def test_provider_failure(status):
    async def run():
        async with httpx.AsyncClient(
            transport=httpx.MockTransport(lambda _: httpx.Response(status))
        ) as client:
            result = await Router([Valhalla(client, "http://localhost:8002")]).route(
                RouteRequest(**REQUEST)
            )
            assert not result.routes
            assert result.providers[0].status == (
                "rate_limited" if status == 429 else "unavailable"
            )

    asyncio.run(run())


def test_one_provider_failure_does_not_cancel_another():
    async def run():
        class Second(Valhalla):
            name = "second"

        def handle(request):
            if request.url.host == "failed":
                return httpx.Response(500)
            return httpx.Response(200, json=response())

        async with httpx.AsyncClient(transport=httpx.MockTransport(handle)) as client:
            router = Router([Valhalla(client, "http://failed"), Second(client, "http://ok")])
            result = await router.route(RouteRequest(**REQUEST))
            assert len(result.routes) == 1
            assert result.routes[0].provider == "second"
            assert [p.status for p in result.providers] == ["unavailable", "ok"]

    asyncio.run(run())


def test_api_requires_token_and_does_not_invent_routes():
    async def run():
        app = create_app(token="test-token", valhalla_url=None)
        async with (
            app.router.lifespan_context(app),
            httpx.AsyncClient(
                transport=httpx.ASGITransport(app=app), base_url="http://test"
            ) as client,
        ):
            assert (await client.get("/health")).status_code == 200
            assert (await client.post("/v1/routes", json=REQUEST)).status_code == 401
            result = await client.post(
                "/v1/routes", json=REQUEST, headers={"Authorization": "Bearer test-token"}
            )
            assert result.status_code == 503
            assert result.json()["detail"]["routes"] == []

    asyncio.run(run())


def test_invalid_json():
    async def run():
        async with httpx.AsyncClient(
            transport=httpx.MockTransport(lambda _: httpx.Response(200, content=b"not-json"))
        ) as client:
            result = await Router([Valhalla(client, "http://localhost:8002")]).route(
                RouteRequest(**REQUEST)
            )
            assert result.providers[0].status == "invalid_response"

    asyncio.run(run())


def test_deadline_and_cancellation():
    async def run():
        started = asyncio.Event()
        cancelled = asyncio.Event()

        async def handle(_):
            started.set()
            try:
                await asyncio.Event().wait()
            finally:
                cancelled.set()

        async with httpx.AsyncClient(transport=httpx.MockTransport(handle)) as client:
            provider = Valhalla(client, "http://localhost:8002")
            result = await Router([provider], deadline_s=0.02).route(RouteRequest(**REQUEST))
            assert result.providers[0].status == "timeout"
            assert cancelled.is_set()
            started.clear()
            cancelled.clear()
            task = asyncio.create_task(Router([provider]).route(RouteRequest(**REQUEST)))
            await asyncio.wait_for(started.wait(), 1)
            task.cancel()
            with pytest.raises(asyncio.CancelledError):
                await task
            assert cancelled.is_set()

    asyncio.run(run())


def test_unconfigured_access_is_closed():
    async def run():
        app = create_app()
        async with (
            app.router.lifespan_context(app),
            httpx.AsyncClient(
                transport=httpx.ASGITransport(app=app), base_url="http://test"
            ) as client,
        ):
            result = await client.post("/v1/routes", json=REQUEST)
            assert result.status_code == 503

    asyncio.run(run())


def test_geometry_comparison_is_opt_in():
    async def run():
        payload = response()
        payload["routes"].append(response(210)["routes"][0])
        async with httpx.AsyncClient(
            transport=httpx.MockTransport(lambda _: httpx.Response(200, json=payload))
        ) as client:
            router = Router([Valhalla(client, "http://localhost:8002")])
            default = await router.route(RouteRequest(**REQUEST))
            assert default.comparison is None
            compared = await router.route(RouteRequest(**REQUEST, compare_geometry=True))
            assert compared.comparison is not None
            assert compared.comparison.status == "ok"
            assert compared.comparison.pairs[0].eta_delta_s == 30
            assert compared.comparison.pairs[0].frechet_distance_m == 0
            assert compared.ranking == default.ranking

    asyncio.run(run())


@pytest.mark.parametrize(("code", "expected"), [
    ("NoSegment", "no_route"),
    ("NoRoute", "no_route"),
    ("InvalidInput", "invalid_response"),
])
def test_valhalla_recognizes_known_no_route_codes(code, expected):
    async def run():
        async with httpx.AsyncClient(
            transport=httpx.MockTransport(lambda _: httpx.Response(400, json={"code": code}))
        ) as client:
            result = await Router([Valhalla(client, "http://localhost:8002")]).route(
                RouteRequest(**REQUEST)
            )
            assert not result.routes
            assert result.providers[0].status == expected

    asyncio.run(run())


def test_route_distance_cannot_ignore_a_large_geometry_detour():
    async def run():
        geometry = [GEOMETRY[0], [54.46, 36.88], GEOMETRY[-1]]
        async with httpx.AsyncClient(
            transport=httpx.MockTransport(lambda _: httpx.Response(200, json=response(180, geometry)))
        ) as client:
            result = await Router([Valhalla(client, "http://localhost:8002")]).route(
                RouteRequest(**REQUEST)
            )
            assert not result.routes
            assert result.providers[0].status == "invalid_response"

    asyncio.run(run())


def test_router_rejects_misattributed_provider_routes():
    async def run():
        class WrongProvider(Valhalla):
            name = "wrong"

            async def routes(self, request):
                return await Valhalla(self.client, "http://upstream").routes(request)

        async with httpx.AsyncClient(
            transport=httpx.MockTransport(lambda _: httpx.Response(200, json=response()))
        ) as client:
            router = Router([WrongProvider(client, "http://upstream"), Valhalla(client, "http://upstream")])
            result = await router.route(RouteRequest(**REQUEST))
            assert [r.provider for r in result.routes] == ["valhalla"]
            assert [p.status for p in result.providers] == ["invalid_response", "ok"]

    asyncio.run(run())


def test_unexpected_provider_failure_is_isolated_and_redacted(caplog):
    async def run():
        class BrokenProvider:
            name = "broken"

            async def routes(self, request):
                raise RuntimeError("sensitive upstream response")

        async with httpx.AsyncClient(
            transport=httpx.MockTransport(lambda _: httpx.Response(200, json=response()))
        ) as client:
            result = await Router([BrokenProvider(), Valhalla(client, "http://upstream")]).route(
                RouteRequest(**REQUEST)
            )
            assert len(result.routes) == 1
            assert [p.status for p in result.providers] == ["unavailable", "ok"]

    asyncio.run(run())
    assert "RuntimeError" in caplog.text
    assert "sensitive upstream response" not in caplog.text

def test_router_validates_geometry_even_when_adapter_does_not():
    from datetime import UTC, datetime

    from rahvane.routing import Route

    class Unchecked:
        name = "unchecked"

        async def routes(self, request):
            return [Route(provider=self.name, duration_s=180, distance_m=1700,
                          geometry=list(reversed(GEOMETRY)), received_at=datetime.now(UTC))]

    result = asyncio.run(Router([Unchecked()]).route(RouteRequest(**REQUEST)))
    assert not result.routes
    assert result.providers[0].status == "invalid_response"


def test_router_rejects_unbounded_candidate_batch():
    from datetime import UTC, datetime

    from rahvane.routing import Route

    class TooMany:
        name = "too-many"

        async def routes(self, request):
            return [Route(provider=self.name, duration_s=180, distance_m=1700,
                          geometry=GEOMETRY, received_at=datetime.now(UTC))] * 4

    result = asyncio.run(Router([TooMany()]).route(RouteRequest(**REQUEST)))
    assert not result.routes
    assert result.providers[0].status == "invalid_response"
