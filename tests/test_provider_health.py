import asyncio

import httpx
import pytest

from rahvane.provider_health import ProviderHealth
from rahvane.routing import ProviderError, Router, RouteRequest, Valhalla

REQUEST = RouteRequest(origin={"lat": 36.84, "lon": 54.43},
                       destination={"lat": 36.85, "lon": 54.44})


def test_circuit_one_probe_and_stale_completion():
    health = ProviderHealth()
    tickets = [health.acquire(0) for _ in range(4)]
    for ticket in tickets[:3]:
        health.finish(ticket, "unavailable", 1)
    assert health.acquire(2) is None
    health.finish(tickets[3], "ok", 2)
    assert health.acquire(2) is None
    probe = health.acquire(31)
    assert probe is not None
    assert health.acquire(31) is None
    health.finish(probe, None, 31)
    probe = health.acquire(31)
    assert probe is not None
    health.finish(probe, "no_route", 31)
    assert health.acquire(31) is not None


def test_rate_limit_opens_immediately():
    health = ProviderHealth()
    ticket = health.acquire(0)
    health.finish(ticket, "rate_limited", 0)
    assert health.acquire(29) is None
    assert health.acquire(30) is not None


def test_invalid_response_not_retried_or_counted_as_transport_failure():
    health = ProviderHealth()
    for _ in range(6):
        ticket = health.acquire(0)
        assert ticket is not None
        health.finish(ticket, "invalid_response", 0)
    assert health.acquire(0) is not None


def test_router_stops_repeated_upstream_failures():
    class Failing:
        name = "failing"

        def __init__(self):
            self.calls = 0

        async def routes(self, request):
            self.calls += 1
            raise ProviderError("unavailable")

    async def run():
        provider = Failing()
        router = Router([provider])
        for _ in range(6):
            result = await router.route(REQUEST)
            assert result.providers[0].status == "unavailable"
        assert provider.calls == 3

    asyncio.run(run())


@pytest.mark.parametrize(("failure", "calls", "status"), [
    (httpx.ConnectTimeout, 2, "timeout"),
    (httpx.ReadTimeout, 1, "timeout"),
    (httpx.ConnectError, 1, "unavailable"),
])
def test_valhalla_retry_only_connect_timeout(failure, calls, status):
    async def run():
        seen = []

        def handle(request):
            seen.append(request)
            raise failure("fixture", request=request)

        async with httpx.AsyncClient(transport=httpx.MockTransport(handle)) as client:
            with pytest.raises(ProviderError) as exc:
                await Valhalla(client, "http://engine").routes(REQUEST)
            assert exc.value.status == status
        assert len(seen) == calls

    asyncio.run(run())


def test_retry_respects_caller_deadline():
    async def run():
        seen = []

        def handle(request):
            seen.append(request)
            raise httpx.ConnectTimeout("fixture", request=request)

        async with httpx.AsyncClient(transport=httpx.MockTransport(handle)) as client:
            result = await Router([Valhalla(client, "http://engine")], deadline_s=.02).route(REQUEST)
        assert result.providers[0].status == "timeout"
        assert len(seen) == 1

    asyncio.run(run())

@pytest.mark.parametrize(("value", "expected"), [
    ("120", 120), ("0", 0), ("-1", 0), ("not a date", 0), (None, 0),
    ("Wed, 01 Jan 2000 00:00:00 GMT", 0),
])
def test_retry_after_parsing(value, expected):
    from rahvane.routing import retry_after_seconds

    assert retry_after_seconds(value) == expected


def test_upstream_retry_after_extends_cooldown():
    async def run():
        seen = []

        def handle(request):
            seen.append(request)
            return httpx.Response(429, headers={"Retry-After": "120"})

        async with httpx.AsyncClient(transport=httpx.MockTransport(handle)) as client:
            router = Router([Valhalla(client, "http://engine")])
            started = asyncio.get_running_loop().time()
            first = await router.route(REQUEST)
            assert first.providers[0].status == "rate_limited"
            assert router.health["valhalla"].open_until >= started + 120
            second = await router.route(REQUEST)
            assert second.providers[0].status == "unavailable"
            assert len(seen) == 1

    asyncio.run(run())


def test_retry_can_recover():
    async def run():
        seen = []

        def handle(request):
            seen.append(request)
            if len(seen) == 1:
                raise httpx.ConnectTimeout("fixture", request=request)
            return httpx.Response(400, json={"code": "NoRoute"})

        async with httpx.AsyncClient(transport=httpx.MockTransport(handle)) as client:
            result = await Router([Valhalla(client, "http://engine")]).route(REQUEST)
        assert result.providers[0].status == "no_route"
        assert len(seen) == 2

    asyncio.run(run())

def test_late_rate_limit_cannot_shorten_or_bypass_cooldown():
    health = ProviderHealth()
    tickets = [health.acquire(0) for _ in range(3)]
    health.finish(tickets[0], "rate_limited", 0, 120)
    health.finish(tickets[1], "rate_limited", 1, 200)
    health.finish(tickets[2], "rate_limited", 2, 30)
    assert health.acquire(200) is None
    assert health.acquire(201) is not None


def test_server_retry_after_pauses_without_retrying():
    async def run():
        seen = []

        def handle(request):
            seen.append(request)
            return httpx.Response(503, headers={"Retry-After": "120"})

        async with httpx.AsyncClient(transport=httpx.MockTransport(handle)) as client:
            router = Router([Valhalla(client, "http://engine")])
            for _ in range(2):
                result = await router.route(REQUEST)
                assert result.providers[0].status == "unavailable"
            assert len(seen) == 1

    asyncio.run(run())


def test_open_circuit_does_not_block_other_provider():
    class Down:
        name = "down"

        async def routes(self, request):
            raise ProviderError("rate_limited")

    class Healthy:
        name = "healthy"

        async def routes(self, request):
            from datetime import UTC, datetime

            from rahvane.routing import Route

            return [Route(provider=self.name, distance_m=1700, duration_s=180,
                          geometry=[(54.43, 36.84), (54.44, 36.85)],
                          received_at=datetime.now(UTC))]

    async def run():
        router = Router([Down(), Healthy()])
        for status in ("rate_limited", "unavailable"):
            result = await router.route(REQUEST)
            assert [row.status for row in result.providers] == [status, "ok"]
            assert [route.provider for route in result.routes] == ["healthy"]

    asyncio.run(run())
