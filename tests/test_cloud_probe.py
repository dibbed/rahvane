import asyncio

import httpx
import pytest

from scripts.cloud_probe import check_routes, measure_batch


def test_route_probe_rejects_reversed_order_and_bad_receipt_count():
    body = {
        "routes": [{"provider": "valhalla", "duration_s": 100, "distance_m": 500}],
        "providers": [{"provider": "valhalla", "status": "ok"}],
        "ranking": {"scores": [{"route_index": 0, "cost_s": 100}],
                    "selection": {"route_index": 0}},
        "trip_receipts": ["fixture"],
    }
    assert check_routes(body, receipts=True) == 1
    with pytest.raises(ValueError):
        check_routes({**body, "trip_receipts": []}, receipts=True)
    with pytest.raises(ValueError):
        check_routes({**body, "ranking": {"scores": [{"route_index": 1, "cost_s": 100}],
                                         "selection": {"route_index": 1}}}, receipts=True)


def test_http_batch_checks_success_and_rejects_non_loopback():
    async def run():
        body = {"routes": [{"provider": "valhalla", "duration_s": 100, "distance_m": 500}],
                "providers": [{"provider": "valhalla", "status": "ok"}],
                "ranking": {"scores": [{"route_index": 0, "cost_s": 100}],
                            "selection": {"route_index": 0}}, "trip_receipts": None}
        transport = httpx.MockTransport(lambda req: httpx.Response(200, json=body))
        async with httpx.AsyncClient(base_url="http://127.0.0.1:8000", transport=transport) as client:
            report = await measure_batch(client, [{"origin": {}, "destination": {}}], 3, 2)
            assert report["requests"] == report["successful"] == 3
            assert report["concurrency"] == 2
        async with httpx.AsyncClient(base_url="https://example.test", transport=transport) as client:
            with pytest.raises(ValueError):
                await measure_batch(client, [{}], 1, 1)
    asyncio.run(run())
