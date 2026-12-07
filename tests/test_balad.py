import asyncio

import httpx
import pytest

from rahvane.balad import BaladSearch
from rahvane.routing import Point, ProviderError

CAMERA = Point(lat=36.84, lon=54.43)


def test_search_uses_the_official_server_contract():
    async def run():
        def handle(request):
            assert request.method == "GET"
            assert request.url.host == "search.services.balad.ir"
            assert request.url.path == "/v5/service/"
            assert request.headers["Authorization"] == "Bearer fixture-key"
            assert dict(request.url.params) == {
                "text": "کافه", "camera": "54.43,36.84", "limit": "3"
            }
            return httpx.Response(200, json={"results": [{
                "id": "fixture:1", "type": "poi", "maintext": "کافه نمونه",
                "subtitle": "گرگان", "center_point": {"lat": 36.85, "lng": 54.44},
            }]})

        async with httpx.AsyncClient(transport=httpx.MockTransport(handle)) as client:
            result = await BaladSearch(client, "fixture-key").search("کافه", camera=CAMERA, limit=3)
        assert result.source == "balad"
        assert result.skipped_count == 0
        assert result.places[0].name == "کافه نمونه"
        assert result.places[0].point == Point(lat=36.85, lon=54.44)
        assert result.places[0].provider_id == "fixture:1"
        assert result.places[0].subtitle == "گرگان"

    asyncio.run(run())


def test_search_does_not_invent_coordinates_or_names():
    async def run():
        payload = {"results": [
            {"maintext": "missing coordinates", "geometry": [[54.4, 36.8]]},
            {"maintext": "bad point", "center_point": {"lat": 91, "lng": 54.44}},
            {"center_point": {"lat": 36.85, "lng": 54.44}},
            {"maintext": "valid", "center_point": {"lat": 36.85, "lng": 54.44}},
        ]}
        async with httpx.AsyncClient(
            transport=httpx.MockTransport(lambda _: httpx.Response(200, json=payload))
        ) as client:
            result = await BaladSearch(client, "fixture-key").search("test", camera=CAMERA)
        assert result.skipped_count == 3
        assert len(result.places) == 1
        assert result.places[0].name == "valid"
        assert result.places[0].provider_id is None

    asyncio.run(run())


def test_empty_search_is_not_a_provider_error():
    async def run():
        async with httpx.AsyncClient(
            transport=httpx.MockTransport(lambda _: httpx.Response(200, json={"results": []}))
        ) as client:
            result = await BaladSearch(client, "fixture-key").search("test", camera=CAMERA)
        assert result.places == []
        assert result.skipped_count == 0

    asyncio.run(run())


@pytest.mark.parametrize(("status", "expected"), [
    (400, "invalid_response"), (401, "unavailable"), (403, "unavailable"),
    (429, "rate_limited"), (500, "unavailable"),
])
def test_search_maps_provider_errors(status, expected):
    async def run():
        async with httpx.AsyncClient(
            transport=httpx.MockTransport(lambda _: httpx.Response(status, content=b"private"))
        ) as client:
            with pytest.raises(ProviderError) as error:
                await BaladSearch(client, "fixture-key").search("test", camera=CAMERA)
            assert error.value.status == expected

    asyncio.run(run())


def test_search_never_follows_redirects_with_a_key():
    async def run():
        calls = []

        def handle(request):
            calls.append(request.url.host)
            return httpx.Response(302, headers={"Location": "https://example.invalid/"})

        async with httpx.AsyncClient(
            transport=httpx.MockTransport(handle), follow_redirects=True
        ) as client:
            with pytest.raises(ProviderError) as error:
                await BaladSearch(client, "fixture-key").search("test", camera=CAMERA)
            assert error.value.status == "unavailable"
        assert calls == ["search.services.balad.ir"]

    asyncio.run(run())


@pytest.mark.parametrize("body", [b"not json", b"{\"results\": null}", b"x" * 1_000_001])
def test_invalid_or_oversized_search_response(body):
    async def run():
        async with httpx.AsyncClient(
            transport=httpx.MockTransport(lambda _: httpx.Response(200, content=body))
        ) as client:
            with pytest.raises(ProviderError) as error:
                await BaladSearch(client, "fixture-key").search("test", camera=CAMERA)
            assert error.value.status == "invalid_response"

    asyncio.run(run())


def test_empty_key_rejected():
    with pytest.raises(ValueError):
        BaladSearch(None, " ")
