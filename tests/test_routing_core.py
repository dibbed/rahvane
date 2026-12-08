import asyncio
from datetime import UTC, datetime

import httpx
import pytest

from rahvane.routing import ProviderError, Route, Router, RouteRequest, Valhalla, validate_route

REQUEST = RouteRequest(
    origin={"lat": 36.84, "lon": 54.43},
    destination={"lat": 36.85, "lon": 54.44},
)
GEOMETRY = [(54.43, 36.84), (54.44, 36.85)]


def candidate(geometry=GEOMETRY, duration=180, distance=1700):
    return Route(provider="fixture", distance_m=distance, duration_s=duration,
                 geometry=geometry, received_at=datetime.now(UTC))


@pytest.mark.parametrize(("geometry", "duration", "reason"), [
    ([(54.434, 36.84), GEOMETRY[1]], 180, "origin_snap"),
    ([GEOMETRY[0], (54.44, 36.854)], 180, "destination_snap"),
    (GEOMETRY, 1, "implausible_speed"),
    ([GEOMETRY[0], (54.46, 36.88), GEOMETRY[1]], 180, "distance_below_shape"),
])
def test_rejection_reason_preserves_provider_status(geometry, duration, reason):
    with pytest.raises(ProviderError) as exc:
        validate_route(candidate(geometry, duration), REQUEST)
    assert exc.value.status == "invalid_response"
    assert exc.value.reason == reason


def test_rejects_degenerate_geometry_even_with_close_endpoints():
    request = RouteRequest(origin={"lat": 36.84, "lon": 54.43},
                           destination={"lat": 36.841, "lon": 54.43})
    with pytest.raises(ProviderError) as exc:
        validate_route(candidate([GEOMETRY[0], GEOMETRY[0]]), request)
    assert exc.value.reason == "degenerate_geometry"


def test_provider_never_follows_redirect():
    async def run():
        visited = []

        def handle(request):
            visited.append(request.url.host)
            return httpx.Response(307, headers={"Location": "https://other.invalid/route"})

        async with httpx.AsyncClient(
            transport=httpx.MockTransport(handle), follow_redirects=True
        ) as client:
            with pytest.raises(ProviderError) as exc:
                await Valhalla(client, "http://engine").routes(REQUEST)
            assert exc.value.status == "unavailable"
        assert visited == ["engine"]

    asyncio.run(run())


class EmptyProvider:
    name = "fixture"

    async def routes(self, request):
        return []


@pytest.mark.parametrize("kwargs", [
    {"deadline_s": 0}, {"deadline_s": float("nan")}, {"deadline_s": float("inf")},
    {"deadline_s": True}, {"concurrency": 0}, {"concurrency": True},
    {"concurrency": 1.5},
])
def test_invalid_router_configuration_fails_early(kwargs):
    with pytest.raises(ValueError):
        Router([EmptyProvider()], **kwargs)


def test_duplicate_provider_names_rejected():
    with pytest.raises(ValueError):
        Router([EmptyProvider(), EmptyProvider()])


def test_router_snapshots_provider_configuration():
    providers = [EmptyProvider()]
    router = Router(providers)
    providers.clear()
    result = asyncio.run(router.route(REQUEST))
    assert [row.provider for row in result.providers] == ["fixture"]


def test_providers_start_concurrently():
    async def run():
        entered = set()
        ready = asyncio.Event()

        class Provider:
            def __init__(self, name):
                self.name = name

            async def routes(self, request):
                entered.add(self.name)
                if len(entered) == 2:
                    ready.set()
                await ready.wait()
                return []

        router = Router([Provider("first"), Provider("second")], deadline_s=2, concurrency=2)
        result = await router.route(REQUEST)
        assert [row.status for row in result.providers] == ["no_route", "no_route"]

    asyncio.run(run())


def test_queued_requests_share_deadline_and_release_slots():
    async def run():
        entered = []

        class Provider:
            name = "fixture"

            async def routes(self, request):
                entered.append(True)
                return []

        router = Router([Provider()], deadline_s=0.02, concurrency=1)
        async with router.slots:
            result = await router.route(REQUEST)
            assert result.providers[0].status == "timeout"
            assert not entered
        result = await router.route(REQUEST)
        assert result.providers[0].status == "no_route"
        assert entered == [True]

    asyncio.run(run())
