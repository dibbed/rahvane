import asyncio

import httpx
import pytest

from rahvane.routing import ProviderError, distance_m
from scripts.explore_engine_coverage import BANDS, explore, sample_cases


def test_reproducible_unique_distance_bands():
    points = [[54.35 + i * .005, 36.78 + j * .005]
              for i in range(30) for j in range(20)]
    roads = {"features": [{"geometry": {"type": "LineString", "coordinates": points}}]}
    rows = sample_cases(roads)
    assert rows == sample_cases(roads)
    assert len(rows) == 300
    pairs = set()
    for lo, hi in BANDS:
        group = [row for row in rows if row["band"] == f"{lo}-{hi}"]
        assert len(group) == 100
        for row in group:
            request = row["request"]
            a, b = [(request[key]["lon"], request[key]["lat"])
                    for key in ("origin", "destination")]
            assert lo <= distance_m(a, b) < hi
            pairs.add((a, b))
    assert len(pairs) == 300


def test_insufficient_vertices():
    with pytest.raises(ValueError, match="vertices"):
        sample_cases({"features": []})


def test_exploratory_report_keeps_rejection_reason(monkeypatch):
    async def reject(client, engine, request):
        if request.origin.lat == 0:
            response = httpx.Response(400, request=httpx.Request("GET", "http://127.0.0.1"))
            raise httpx.HTTPStatusError("outside", request=response.request, response=response)
        raise ProviderError("invalid_response", reason="origin_snap")

    monkeypatch.setattr("scripts.explore_engine_coverage.request_route", reject)
    points = [[54.35 + i * .005, 36.78 + j * .005]
              for i in range(30) for j in range(20)]
    roads = {"features": [{"geometry": {"type": "LineString", "coordinates": points}}]}
    report = asyncio.run(explore("valhalla", sample_cases(roads)))
    assert report["counts"] == {"invalid_response": 300}
    assert report["rejection_reasons"] == {"origin_snap": 300}
    assert report["outside_graph"] == "http_400"
