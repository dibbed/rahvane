import asyncio

import pytest
from fastapi import FastAPI

from scripts import benchmark as bench
from scripts.benchmark import percentiles


def test_percentiles_use_nearest_rank():
    assert percentiles([9, 1, 2, 3]) == {
        "p50_ms": 2,
        "p95_ms": 9,
        "p99_ms": 9,
    }


def test_empty_percentiles_are_not_fabricated():
    assert percentiles([]) is None


@pytest.mark.parametrize(
    ("url", "repeat", "workers"),
    [
        ("http://example.test", 1, 2),
        ("http://127.0.0.1", 61, 2),
        ("http://127.0.0.1", 1, 9),
    ],
)
def test_concurrent_load_is_bounded(url, repeat, workers):
    with pytest.raises(ValueError):
        bench.validate_load(url, 2, repeat, workers)


def test_concurrent_load_preserves_order_and_counts_failures(monkeypatch):
    app = FastAPI()
    active = peak = 0

    @app.post("/v1/routes")
    async def routes(body: dict):
        nonlocal active, peak
        active += 1
        peak = max(peak, active)
        await asyncio.sleep(0.01)
        active -= 1
        route = {"provider": "test", "distance_m": 1, "duration_s": 1}
        return {"routes": [route] if body["origin"]["lat"] == 10 else []}

    monkeypatch.setattr(bench, "create_app", lambda **kwargs: app)
    cases = [
        {
            "name": name,
            "request": {"origin": {"lat": lat, "lon": 1}, "destination": {"lat": 13, "lon": 2}},
        }
        for name, lat in (("hit", 10), ("miss", 11), ("again", 10))
    ]
    report = asyncio.run(bench.benchmark("http://127.0.0.1", cases, 1, 2))

    assert peak == 2
    assert report["concurrency"] == 2
    assert report["requests"] == 3
    assert report["successful"] == 2
    assert report["status_counts"] == {"200": 3}
    assert [row["scenario"] for row in report["rows"]] == ["hit", "miss", "again"]
