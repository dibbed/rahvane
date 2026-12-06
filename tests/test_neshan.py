import asyncio

import httpx
import pytest

from rahvane import neshan
from rahvane.routing import ProviderError, Router, RouteRequest, Valhalla

REQUEST = RouteRequest(
    origin={"lat": 36.84, "lon": 54.43},
    destination={"lat": 36.85, "lon": 54.44},
)
# Synthetic precision-5 coordinates encoded as latitude, longitude deltas.
POLYLINE = "_iz_FozekIo}@o}@"
GEOMETRY = [(54.43, 36.84), (54.44, 36.85)]


def payload():
    return {"routes": [{
        "overview_polyline": {"points": POLYLINE},
        "legs": [{"distance": {"value": 1700}, "duration": {"value": 180}}],
    }]}


def test_polyline_precision_and_coordinate_order():
    assert neshan.decode_polyline(POLYLINE) == GEOMETRY
    assert neshan.decode_polyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@", 5) == [
        (-120.2, 38.5), (-120.95, 40.7), (-126.453, 43.252)
    ]


@pytest.mark.parametrize("value", ["", "?", "_", "!!!!", "\u2603", "~~~~~~~~~?"])
def test_malformed_polyline_is_rejected(value):
    with pytest.raises(ValueError):
        neshan.decode_polyline(value)


def test_precision_six_is_explicit():
    assert neshan.decode_polyline("??AA", 6) == [(0.0, 0.0), (0.000001, 0.000001)]


def test_official_contract_normalizes_response():
    async def run():
        def handle(request):
            assert request.method == "GET"
            assert request.url.host == "api.neshan.org"
            assert request.url.path == "/v4/direction"
            assert request.headers["Api-Key"] == "fixture-key"
            assert request.url.params["origin"] == "36.84,54.43"
            assert request.url.params["destination"] == "36.85,54.44"
            assert request.url.params["type"] == "car"
            assert request.url.params["alternative"] == "true"
            return httpx.Response(200, json=payload())

        async with httpx.AsyncClient(transport=httpx.MockTransport(handle)) as client:
            routes = await neshan.Neshan(client, "fixture-key").routes(REQUEST)
            assert len(routes) == 1
            assert routes[0].provider == "neshan"
            assert routes[0].distance_m == 1700
            assert routes[0].duration_s == 180
            assert routes[0].geometry == GEOMETRY
            assert routes[0].traffic_status == "unknown"

    asyncio.run(run())


@pytest.mark.parametrize(("code", "status"), [
    (429, "rate_limited"), (481, "rate_limited"), (482, "rate_limited"),
    (480, "unavailable"), (484, "unavailable"), (500, "unavailable"),
    (400, "invalid_response"),
])
def test_provider_errors(code, status):
    async def run():
        async with httpx.AsyncClient(
            transport=httpx.MockTransport(lambda _: httpx.Response(code))
        ) as client:
            with pytest.raises(ProviderError) as exc:
                await neshan.Neshan(client, "fixture-key").routes(REQUEST)
            assert exc.value.status == status

    asyncio.run(run())


def test_no_key_is_rejected():
    with pytest.raises(ValueError):
        neshan.Neshan(None, "")


def test_does_not_follow_redirect_with_key():
    async def run():
        def handle(request):
            assert request.url.host == "api.neshan.org"
            return httpx.Response(302, headers={"Location": "https://example.com/"})

        async with httpx.AsyncClient(
            transport=httpx.MockTransport(handle), follow_redirects=True
        ) as client:
            with pytest.raises(ProviderError):
                await neshan.Neshan(client, "fixture-key").routes(REQUEST)

    asyncio.run(run())


@pytest.mark.parametrize(
    ("body", "status"),
    [
        ({"routes": []}, "no_route"),
        ({"routes": [{"legs": []}]}, "invalid_response"),
        ({"routes": "not-a-list"}, "invalid_response"),
    ],
)
def test_invalid_or_empty_provider_payload(body, status):
    async def run():
        async with httpx.AsyncClient(
            transport=httpx.MockTransport(lambda _: httpx.Response(200, json=body))
        ) as client:
            with pytest.raises(ProviderError) as exc:
                await neshan.Neshan(client, "fixture-key").routes(REQUEST)
            assert exc.value.status == status

    asyncio.run(run())


def test_two_provider_contract_preserves_provenance():
    async def run():
        def handle(request):
            if request.url.host == "api.neshan.org":
                return httpx.Response(200, json=payload())
            return httpx.Response(
                200,
                json={
                    "code": "Ok",
                    "routes": [
                        {
                            "duration": 200,
                            "distance": 1700,
                            "geometry": {"type": "LineString", "coordinates": GEOMETRY},
                        }
                    ],
                },
            )

        async with httpx.AsyncClient(transport=httpx.MockTransport(handle)) as client:
            router = Router([
                Valhalla(client, "http://localhost:8002"),
                neshan.Neshan(client, "fixture-key"),
            ])
            result = await router.route(REQUEST.model_copy(update={"compare_geometry": True}))
            assert [r.provider for r in result.routes] == ["valhalla", "neshan"]
            assert [p.status for p in result.providers] == ["ok", "ok"]
            assert result.ranking.identical_geometry_groups == [[0, 1]]
            assert result.comparison is not None
            assert result.comparison.pairs[0].eta_delta_s == -20
            assert result.comparison.pairs[0].frechet_distance_m == 0

    asyncio.run(run())
