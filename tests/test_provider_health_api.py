import asyncio

import httpx

from rahvane.api import create_app
from rahvane.routing import ProviderError, Router, RouteRequest

REQUEST = RouteRequest(origin={"lat": 36.84, "lon": 54.43},
                       destination={"lat": 36.85, "lon": 54.44})


def test_health_endpoint_requires_token_and_reports_no_configured_provider():
    async def run():
        app = create_app(token="test-token")
        async with (
            app.router.lifespan_context(app),
            httpx.AsyncClient(transport=httpx.ASGITransport(app=app),
                              base_url="http://test") as client,
        ):
            assert (await client.get("/v1/providers/health")).status_code == 401
            response = await client.get("/v1/providers/health",
                                        headers={"Authorization": "Bearer test-token"})
            assert response.status_code == 200
            assert response.headers["Cache-Control"] == "no-store"
            assert response.json() == {"providers": []}

    asyncio.run(run())


def test_health_reports_observed_failures_without_probing():
    class Down:
        name = "fixture"

        def __init__(self):
            self.calls = 0

        async def routes(self, request):
            self.calls += 1
            raise ProviderError("unavailable")

    async def run():
        provider = Down()
        app = create_app(token="test-token")
        headers = {"Authorization": "Bearer test-token"}
        async with (
            app.router.lifespan_context(app),
            httpx.AsyncClient(transport=httpx.ASGITransport(app=app),
                              base_url="http://test") as client,
        ):
            app.state.router = Router([provider])
            response = await client.get("/v1/providers/health", headers=headers)
            initial = response.json()["providers"][0]
            assert initial["circuit"] == "closed"
            assert initial["last_status"] is None
            assert initial["completed"] == 0
            assert provider.calls == 0
            for _ in range(5):
                result = await app.state.router.route(REQUEST)
                assert result.providers[0].status == "unavailable"
            response = await client.get("/v1/providers/health", headers=headers)
            snapshot = response.json()["providers"][0]
            assert snapshot["provider"] == "fixture"
            assert snapshot["circuit"] == "open"
            assert snapshot["last_status"] == "unavailable"
            assert snapshot["completed"] == 3
            assert snapshot["blocked"] == 2
            assert 0 < snapshot["retry_after_s"] <= 30
            assert provider.calls == 3
            assert "36.84" not in response.text

    asyncio.run(run())


def test_reading_health_does_not_consume_half_open_probe():
    async def run():
        app = create_app(token="test-token", valhalla_url="http://engine")
        async with (
            app.router.lifespan_context(app),
            httpx.AsyncClient(transport=httpx.ASGITransport(app=app),
                              base_url="http://test") as client,
        ):
            health = app.state.router.health["valhalla"]
            now = asyncio.get_running_loop().time()
            health.finish(health.acquire(now - 31), "rate_limited", now - 31)
            response = await client.get("/v1/providers/health",
                                        headers={"Authorization": "Bearer test-token"})
            assert response.json()["providers"][0]["circuit"] == "half_open"
            assert health.acquire(now) is not None
            assert health.acquire(now) is None

    asyncio.run(run())

def test_cancelled_provider_call_is_not_a_completed_failure():
    async def run():
        started = asyncio.Event()

        class Waiting:
            name = "waiting"

            async def routes(self, request):
                started.set()
                await asyncio.Event().wait()

        router = Router([Waiting()])
        task = asyncio.create_task(router.route(REQUEST))
        await asyncio.wait_for(started.wait(), 1)
        assert router.provider_health().providers[0].inflight == 1
        task.cancel()
        try:
            await task
        except asyncio.CancelledError:
            pass
        else:
            raise AssertionError("Cancellation was swallowed")
        snapshot = router.provider_health().providers[0]
        assert snapshot.inflight == 0
        assert snapshot.cancelled == 1
        assert snapshot.completed == 0
        assert snapshot.last_status is None
        assert snapshot.circuit == "closed"

    asyncio.run(run())
