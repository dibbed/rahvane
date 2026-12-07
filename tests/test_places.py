import asyncio
import json

import httpx
import pytest

from rahvane.api import create_app
from rahvane.places import PlaceIndex, normalize_name

PLACES = [
    {"name": "بیمارستان امام", "aliases": ["بيمارستان امام"], "point": {"lat": 36.84, "lon": 54.43}},
    {"name": "پارک شهر", "aliases": ["City Park"], "point": {"lat": 36.85, "lon": 54.44}},
    {"name": "پارک شهر جدید", "aliases": [], "point": {"lat": 36.86, "lon": 54.44}},
]


def test_normalization():
    assert normalize_name("  كوي‌ شماره ۱۲  ") == "کوی شماره 12"
    assert normalize_name("بِيمارستان") == "بیمارستان"


def test_exact_name_first_and_alias():
    index = PlaceIndex(PLACES)
    assert [p.name for p in index.search("پارك شهر", 2)] == ["پارک شهر", "پارک شهر جدید"]
    assert index.search("CITY park", 5)[0].name == "پارک شهر"
    assert index.search("نام ناشناخته", 5) == []


@pytest.mark.parametrize("query", [" ", "‌", "x", "a" * 121])
def test_query_bounds(query):
    with pytest.raises(ValueError):
        PlaceIndex(PLACES).search(query, 5)


def test_api_is_authenticated_and_returns_coordinates(tmp_path):
    path = tmp_path / "places.json"
    path.write_text(json.dumps(PLACES), encoding="utf-8")

    async def run():
        app = create_app(token="test", places_path=str(path))
        async with (
            app.router.lifespan_context(app),
            httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client,
        ):
            body = {"query": "پارك شهر", "limit": 1}
            assert (await client.post("/v1/places/search", json=body)).status_code == 401
            headers = {"Authorization": "Bearer test"}
            response = await client.post("/v1/places/search", json=body, headers=headers)
            assert response.status_code == 200
            assert response.json()["source"] == "openstreetmap"
            assert response.json()["places"][0]["point"] == {"lat": 36.85, "lon": 54.44}
            assert (await client.post("/v1/places/search", json={"query": "x"},
                                      headers=headers)).status_code == 422

    asyncio.run(run())


def test_unconfigured_index_is_unavailable():
    async def run():
        app = create_app(token="test")
        async with (
            app.router.lifespan_context(app),
            httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client,
        ):
            response = await client.post("/v1/places/search", json={"query": "پارک"},
                                         headers={"Authorization": "Bearer test"})
            assert response.status_code == 503

    asyncio.run(run())


def test_builder_preserves_road_point_and_aliases(tmp_path):
    from scripts.build_places import build_index

    points = tmp_path / "points.geojson"
    roads = tmp_path / "roads.geojson"
    points.write_text(json.dumps({
        "type": "FeatureCollection", "features": [{
            "type": "Feature", "properties": {"name": "City Park", "name:fa": "پارک شهر"},
            "geometry": {"type": "Point", "coordinates": [54.44, 36.85]},
        }],
    }), encoding="utf-8")
    roads.write_text(json.dumps({
        "type": "FeatureCollection", "features": [{
            "type": "Feature", "properties": {"name": "خیابان جامی"},
            "geometry": {"type": "LineString", "coordinates": [
                [54.43, 36.84], [54.44, 36.85], [54.45, 36.86],
            ]},
        }],
    }), encoding="utf-8")
    park, road = build_index(points, roads)
    assert park.name == "پارک شهر"
    assert park.aliases == ("City Park",)
    assert road.kind == "road"
    assert road.point.lat == 36.85
    assert road.point.lon == 54.44

def test_persian_numbered_places_do_not_match_different_numbers():
    names = ("کوچه ۱", "کوچه ۱۰", "کوچه ۲۱", "کوچه ۱۲", "کوچه ۱، شمالی")
    index = PlaceIndex([
        {"name": name, "point": {"lat": 36.84, "lon": 54.43}}
        for name in names
    ])

    assert [p.name for p in index.search("کوچه ١")] == ["کوچه ۱", "کوچه ۱، شمالی"]
    assert [p.name for p in index.search("۱۲ کوچه")] == ["کوچه ۱۲"]
    assert index.search("کوچه ۲") == []
    assert len(index.search("کوچ")) == len(names)


def test_compound_road_numbers_are_not_component_numbers():
    names = ("رازی ۱", "رازی ۱۶", "رازی 16/1", "رازی 1 / 6")
    index = PlaceIndex([
        {"name": name, "point": {"lat": 36.84, "lon": 54.43}}
        for name in names
    ])
    assert [place.name for place in index.search("رازی ۱")] == ["رازی ۱"]
    assert [place.name for place in index.search("رازی ۱۶")] == ["رازی ۱۶"]
    assert [place.name for place in index.search("رازي ۱۶ / ۱")] == ["رازی 16/1"]


def test_nearby_places_break_ties_without_overriding_name_quality():
    index = PlaceIndex([
        {"name": "پارک شهر", "point": {"lat": 36.86, "lon": 54.45}},
        {"name": "پارک شهر جدید", "point": {"lat": 36.84001, "lon": 54.43}},
        {"name": "پارک شهر", "point": {"lat": 36.841, "lon": 54.43}},
    ])
    near = {"lat": 36.84, "lon": 54.43}
    result = index.search("پارک شهر", 3, near=near)
    assert [place.point.lat for place in result] == [36.841, 36.86, 36.84001]
    assert [place.point.lat for place in index.search("پارک شهر", 3)] == [36.86, 36.841, 36.84001]


def test_search_location_is_optional_and_validated(tmp_path):
    path = tmp_path / "places.json"
    path.write_text(json.dumps(PLACES), encoding="utf-8")

    async def run():
        app = create_app(token="test", places_path=str(path))
        async with (
            app.router.lifespan_context(app),
            httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client,
        ):
            headers = {"Authorization": "Bearer test"}
            endpoint = "/v1/places/search"
            body = {"query": "پارک شهر", "near": {"lat": 36.85, "lon": 54.44}}
            assert (await client.post(endpoint, json=body, headers=headers)).status_code == 200
            body["near"]["lat"] = 91
            assert (await client.post(endpoint, json=body, headers=headers)).status_code == 422

    asyncio.run(run())

def test_authenticated_place_snapshot(tmp_path):
    path = tmp_path / "places.json"
    path.write_text(json.dumps(PLACES), encoding="utf-8")

    async def run():
        for configured in (False, True):
            app = create_app(token="test", places_path=str(path) if configured else None)
            async with (
                app.router.lifespan_context(app),
                httpx.AsyncClient(
                    transport=httpx.ASGITransport(app=app), base_url="http://test"
                ) as client,
            ):
                endpoint = "/v1/places/index"
                assert (await client.get(endpoint)).status_code == 401
                response = await client.get(endpoint, headers={"Authorization": "Bearer test"})
                assert response.status_code == (200 if configured else 503)
                if configured:
                    assert response.headers["cache-control"] == "no-store"
                    snapshot = response.json()
                    assert snapshot["source"] == "openstreetmap"
                    assert [row["name"] for row in snapshot["places"]] == [
                        row["name"] for row in PLACES
                    ]
                    assert snapshot["places"][0]["aliases"] == PLACES[0]["aliases"]

    asyncio.run(run())


def test_builder_imports_only_explicit_numeric_addresses(tmp_path):
    from scripts.build_places import build_index

    points = tmp_path / "points.geojson"
    roads = tmp_path / "roads.geojson"
    addresses = tmp_path / "addresses.geojson"
    for path in (points, roads):
        path.write_text(json.dumps({"type": "FeatureCollection", "features": []}))
    rows = [
        {"addr:street": "خیابان ۱", "addr:housenumber": "۱۲"},
        {"addr:street": "خیابان ۱", "addr:housenumber": "۱"},
        {"addr:street": "خیابان ۱", "addr:housenumber": "۱۲/۱"},
        {"addr:street": "خیابان ۱", "addr:housenumber": "12A"},
        {"addr:housenumber": "۱۲"},
    ]
    addresses.write_text(json.dumps({
        "type": "FeatureCollection", "features": [
            {"type": "Feature", "properties": props,
             "geometry": {"type": "Point", "coordinates": [54.43 + i / 1000, 36.84]}}
            for i, props in enumerate(rows)
        ],
    }), encoding="utf-8")
    places = build_index(points, roads, addresses=addresses)
    assert len(places) == 3
    assert {place.kind for place in places} == {"address"}
    index = PlaceIndex([place.model_dump() for place in places])
    assert [p.name for p in index.search("خيابان ١ پلاک ١")] == ["خیابان ۱ پلاک ۱"]
    assert [p.name for p in index.search("خیابان ۱ ۱۲/۱")] == ["خیابان ۱ پلاک ۱۲/۱"]
    assert not index.search("خیابان ۱ پلاک ۲")
    assert not index.search("خیابان ۱")
