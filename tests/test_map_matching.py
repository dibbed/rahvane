import asyncio
import json

import httpx
import pytest

from rahvane.map_matching import MatchRequest, match_trace, parse_match


def sample_request():
    return MatchRequest(consent=True, samples=[
        {"point": {"lat": 36.84 + i * 0.0001, "lon": 54.43},
         "accuracy_m": 8, "elapsed_ms": 1000 + i * 3000}
        for i in range(3)
    ])


def payload():
    req = sample_request()
    return {
        "units": "kilometers", "alternate_paths": [],
        "edges": [{"id": 42}, {"id": 43}],
        "matched_points": [
            {"lat": s.point.lat, "lon": s.point.lon, "type": "matched",
             "edge_index": min(i, 1), "distance_along_edge": i * 0.3,
             "distance_from_trace_point": 0}
            for i, s in enumerate(req.samples)
        ],
    }


def test_engine_candidate_is_not_certainty():
    result = parse_match(payload(), sample_request())
    assert result.status == "candidate"
    assert [point.edge_id for point in result.points] == ["42", "43", "43"]
    assert result.points[0].offset_m == 0


@pytest.mark.parametrize("damage", ["alternate", "unmatched", "interpolated", "gap", "bad_index", "jump", "offset"])
def test_uncertain_or_invalid_trace_never_returns_partial_matches(damage):
    data = payload()
    if damage == "alternate":
        data["alternate_paths"] = [{}]
    elif damage in ("unmatched", "interpolated"):
        data["matched_points"][1]["type"] = damage
    elif damage == "gap":
        data["matched_points"][1]["begin_route_discontinuity"] = True
    elif damage == "bad_index":
        data["matched_points"][1]["edge_index"] = 20
    elif damage == "jump":
        data["matched_points"][1]["lat"] += 0.1
    else:
        data["matched_points"][1]["distance_from_trace_point"] = 20
    result = parse_match(data, sample_request())
    assert result.status == "uncertain"
    assert result.points == []


@pytest.mark.parametrize("damage", ["consent", "gap", "accuracy", "speed"])
def test_rejects_bad_sample_windows(damage):
    data = sample_request().model_dump()
    if damage == "consent":
        data["consent"] = False
    elif damage == "gap":
        data["samples"][2]["elapsed_ms"] += 20_000
    elif damage == "accuracy":
        data["samples"][2]["accuracy_m"] = 100
    else:
        data["samples"][2]["point"]["lat"] += 0.1
    with pytest.raises(ValueError):
        MatchRequest.model_validate(data)


def test_uses_local_map_snap_and_no_wall_clock():
    def respond(request):
        assert request.url.path == "/trace_attributes"
        body = json.loads(request.content)
        assert body["shape_match"] == "map_snap"
        assert body["costing"] == "auto"
        assert all(set(point) == {"lat", "lon"} for point in body["shape"])
        return httpx.Response(200, json=payload())

    async def run():
        async with httpx.AsyncClient(transport=httpx.MockTransport(respond)) as client:
            return await match_trace(client, "http://local", sample_request())

    assert asyncio.run(run()).status == "candidate"


def test_match_api_requires_auth_consent_and_explicit_configuration(monkeypatch):
    from rahvane.api import create_app
    from rahvane.map_matching import MatchResult

    calls = []

    async def engine(client, url, request):
        calls.append(url)
        return MatchResult(status="uncertain")

    monkeypatch.setattr("rahvane.api.match_trace", engine)

    async def run():
        for enabled in (False, True):
            app = create_app(token="test", valhalla_url="http://local", enable_map_matching=enabled)
            async with (
                app.router.lifespan_context(app),
                httpx.AsyncClient(
                    transport=httpx.ASGITransport(app=app), base_url="http://test"
                ) as client,
            ):
                endpoint = "/v1/match"
                body = sample_request().model_dump()
                headers = {"Authorization": "Bearer test"}
                assert (await client.post(endpoint, json=body)).status_code == 401
                response = await client.post(endpoint, json=body, headers=headers)
                assert response.status_code == (200 if enabled else 503)
                if enabled:
                    assert response.json() == {"status": "uncertain", "points": []}
                    assert response.headers["cache-control"] == "no-store"
                    body["consent"] = False
                    assert (await client.post(endpoint, json=body, headers=headers)).status_code == 422

    asyncio.run(run())
    assert calls == ["http://local"]
