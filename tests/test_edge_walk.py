import asyncio

import httpx
import pytest

from rahvane.edge_walk import locate_length, match_route


def test_edge_walk_resolves_only_the_matching_directed_id():
    calls = []

    def respond(request):
        import json

        body = json.loads(request.content)
        calls.append(request.url.path)
        if request.url.path == "/trace_attributes":
            assert body["shape_match"] == "edge_walk"
            assert body["shape"] == [{"lat": 36.0, "lon": 54.0}, {"lat": 36.1, "lon": 54.1}]
            return httpx.Response(200, json={
                "units": "kilometers", "alternate_paths": [],
                "edges": [{"id": 7, "begin_shape_index": 0, "end_shape_index": 1,
                           "length": 0.02, "source_percent_along": 0.5}],
            })
        assert request.url.path == "/locate"
        assert body["verbose"] is True
        return httpx.Response(200, json=[{"edges": [
            {"edge_id": {"value": 8}, "edge": {"geo_attributes": {"length": 90}}},
            {"edge_id": {"value": 7}, "edge": {"geo_attributes": {"length": 40}}},
        ]}])

    async def run():
        async with httpx.AsyncClient(transport=httpx.MockTransport(respond)) as client:
            return await match_route(client, "http://test", [(54.0, 36.0), (54.1, 36.1)], "g")

    _, lengths = asyncio.run(run())
    assert lengths == {7: 40}
    assert calls == ["/trace_attributes", "/locate"]


def test_trace_must_cover_the_entire_shape():
    def respond(request):
        return httpx.Response(200, json={
            "units": "kilometers", "alternate_paths": [],
            "edges": [{"id": 7, "begin_shape_index": 0, "end_shape_index": 1,
                       "length": 0.1}],
        })

    async def run():
        async with httpx.AsyncClient(transport=httpx.MockTransport(respond)) as client:
            await match_route(client, "http://test", [(54, 36), (54.1, 36.1), (54.2, 36.2)], "g")

    with pytest.raises(ValueError, match="shape"):
        asyncio.run(run())


def test_locate_rejects_missing_directed_edge():
    with pytest.raises(ValueError, match="directed edge"):
        locate_length([{"edges": [
            {"edge_id": {"value": 8}, "edge": {"geo_attributes": {"length": 40}}},
        ]}], 7)


def test_locate_rejects_conflicting_canonical_lengths():
    with pytest.raises(ValueError, match="inconsistent"):
        locate_length([{"edges": [
            {"edge_id": {"value": 7}, "edge": {"geo_attributes": {"length": 40}}},
            {"edge_id": {"value": 7}, "edge": {"geo_attributes": {"length": 41}}},
        ]}], 7)
