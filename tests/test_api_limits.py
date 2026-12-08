import asyncio

import httpx

from rahvane.api import create_app


def test_body_limit_applies_to_streamed_requests():
    async def run():
        app = create_app(token="test", max_body_bytes=64)
        async with (
            app.router.lifespan_context(app),
            httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client,
        ):
            async def body():
                for _ in range(3):
                    yield b"x" * 32

            response = await client.post("/v1/routes", content=body())
            assert response.status_code == 413
            assert response.headers["cache-control"] == "no-store"
            assert (await client.get("/health")).status_code == 200

    asyncio.run(run())


def test_rate_limit_has_retry_after():
    async def run():
        app = create_app(token="test", requests_per_minute=2)
        async with (
            app.router.lifespan_context(app),
            httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client,
        ):
            for _ in range(2):
                assert (await client.post("/v1/routes", json={})).status_code == 401
            response = await client.post("/v1/routes", json={})
            assert response.status_code == 429
            assert int(response.headers["retry-after"]) >= 1
            assert (await client.get("/health")).status_code == 200

    asyncio.run(run())


def test_validation_does_not_echo_sensitive_input():
    async def run():
        app = create_app(token="test")
        async with (
            app.router.lifespan_context(app),
            httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client,
        ):
            response = await client.post(
                "/v1/routes", json={"unexpected": "sensitive-value"},
                headers={"Authorization": "Bearer test"},
            )
            assert response.status_code == 422
            assert "sensitive-value" not in response.text
            assert response.headers["cache-control"] == "no-store"

    asyncio.run(run())

def test_inflight_limit_rejects_busy_requests_and_recovers_after_cancellation():
    async def run():
        app = create_app(token="test", max_inflight_requests=1)
        async with (
            app.router.lifespan_context(app),
            httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client,
        ):
            entered = asyncio.Event()
            blocked = asyncio.Event()

            async def body():
                entered.set()
                await blocked.wait()
                yield b"{}"

            task = asyncio.create_task(client.post("/v1/routes", content=body()))
            try:
                await asyncio.wait_for(entered.wait(), 2)
                busy = await client.post("/v1/routes", json={})
                assert busy.status_code == 503
                assert busy.headers["retry-after"] == "1"
                assert busy.headers["cache-control"] == "no-store"
                assert (await client.get("/health")).status_code == 200
            finally:
                task.cancel()
                await asyncio.gather(task, return_exceptions=True)
            assert (await client.post("/v1/routes", json={})).status_code == 401

    asyncio.run(run())
