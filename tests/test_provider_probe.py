import asyncio

import httpx
import pytest

from scripts.provider_probe import probe


def test_missing_key_makes_no_request():
    def handle(request):
        pytest.fail("A missing key must not make a network request")

    async def run():
        async with httpx.AsyncClient(transport=httpx.MockTransport(handle)) as client:
            return await probe(client, "neshan", None)

    assert asyncio.run(run()) == {"provider": "neshan", "status": "missing_key", "requests": 0}


def test_neshan_rejection_reports_no_secret_or_body():
    seen = []

    def handle(request):
        seen.append(request)
        assert request.url.host == "api.neshan.org"
        assert request.headers["Api-Key"] == "private-fixture"
        return httpx.Response(480, text="private-fixture")

    async def run():
        async with httpx.AsyncClient(transport=httpx.MockTransport(handle)) as client:
            return await probe(client, "neshan", "private-fixture")

    result = asyncio.run(run())
    assert result == {"provider": "neshan", "status": "unavailable", "requests": 1}
    assert len(seen) == 1
    assert "private-fixture" not in str(result)


def test_balad_success_reports_counts_only():
    seen = []

    def handle(request):
        seen.append(request)
        assert request.url.host == "search.services.balad.ir"
        assert request.headers["Authorization"] == "Bearer private-fixture"
        return httpx.Response(200, json={"results": [{
            "maintext": "fixture-name", "center_point": {"lat": 36.85, "lng": 54.44},
        }]})

    async def run():
        async with httpx.AsyncClient(transport=httpx.MockTransport(handle)) as client:
            return await probe(client, "balad", "private-fixture")

    result = asyncio.run(run())
    assert result == {"provider": "balad", "status": "ok", "requests": 1,
                      "places": 1, "skipped": 0}
    assert len(seen) == 1
    assert "fixture-name" not in str(result)


def test_empty_search_does_not_claim_successful_candidate():
    async def run():
        async with httpx.AsyncClient(transport=httpx.MockTransport(
            lambda _: httpx.Response(200, json={"results": []})
        )) as client:
            return await probe(client, "balad", "fixture-key")

    assert asyncio.run(run())["status"] == "no_candidate"

def test_neshan_valid_response_reports_only_route_count():
    from datetime import UTC, datetime

    from rahvane.routing import Route

    async def route(self, request):
        assert request.alternates == 1
        return [Route(provider="neshan", distance_m=1700, duration_s=180,
                      geometry=[(54.43, 36.84), (54.44, 36.85)],
                      received_at=datetime.now(UTC))]

    from unittest.mock import patch

    async def run():
        with patch("scripts.provider_probe.Neshan.routes", route):
            async with httpx.AsyncClient() as client:
                return await probe(client, "neshan", "fixture-key")

    assert asyncio.run(run()) == {"provider": "neshan", "status": "ok",
                                  "requests": 1, "routes": 1}
