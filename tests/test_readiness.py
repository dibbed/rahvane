import asyncio

import httpx
import pytest

from rahvane.api import create_app

STATUS = {"version": "3.8.3", "tileset_last_modified": 1_796_000_000}


@pytest.mark.parametrize(("upstream", "expected"), [
    (None, 503),
    (httpx.Response(200, json=STATUS), 200),
    (httpx.Response(200, json={"version": "3.8.3"}), 503),
    (httpx.Response(200, json={**STATUS, "tileset_last_modified": True}), 503),
    (httpx.Response(200, json={**STATUS, "tileset_last_modified": 0}), 503),
    (httpx.Response(200, content=b"not json"), 503),
    (httpx.Response(200, content=b"x" * 8193), 503),
    (httpx.Response(302, headers={"location": "https://example.invalid/"}), 503),
    (httpx.Response(503), 503),
    (httpx.ConnectError("unavailable"), 503),
])
def test_readiness_is_separate_from_liveness(monkeypatch, upstream, expected):
    client_class = httpx.AsyncClient
    requests = []

    def respond(request):
        requests.append((request.method, str(request.url)))
        if isinstance(upstream, Exception):
            raise upstream
        assert upstream is not None
        return upstream

    def upstream_client(**kwargs):
        return client_class(transport=httpx.MockTransport(respond), **kwargs)

    monkeypatch.setattr("rahvane.api.httpx.AsyncClient", upstream_client)

    async def run():
        app = create_app(valhalla_url="http://valhalla:8002" if upstream is not None else None)
        async with (
            app.router.lifespan_context(app),
            client_class(transport=httpx.ASGITransport(app=app), base_url="http://test") as client,
        ):
            assert (await client.get("/health")).json() == {"status": "ok"}
            assert requests == []
            result = await client.get("/ready")
            assert result.status_code == expected
            assert result.json() == {"status": "ready" if expected == 200 else "not ready"}
            assert result.headers["cache-control"] == "no-store"
        assert requests == ([] if upstream is None else [("GET", "http://valhalla:8002/status")])

    asyncio.run(run())
