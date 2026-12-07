import asyncio
import json

import httpx
import pytest

from rahvane.api import create_app

MAP = {"type": "FeatureCollection", "features": [
    {"type": "Feature", "properties": {}, "geometry": {
        "type": "LineString", "coordinates": [[54.43, 36.84], [54.44, 36.85]],
    }},
]}


def test_map_requires_authentication_and_configured_data(tmp_path):
    path = tmp_path / "roads.geojson"
    path.write_text(json.dumps(MAP), encoding="utf-8")

    async def run():
        for configured in (None, str(path)):
            app = create_app(token="test", roads_path=configured)
            async with (
                app.router.lifespan_context(app),
                httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client,
            ):
                assert (await client.get("/v1/map/roads")).status_code == 401
                response = await client.get("/v1/map/roads", headers={"Authorization": "Bearer test"})
                assert response.status_code == (200 if configured else 503)
                if configured:
                    assert response.json() == MAP
                    assert response.headers["content-type"] == "application/geo+json"
                    assert response.headers["cache-control"] == "no-store"

    asyncio.run(run())


def test_invalid_map_fails_startup(tmp_path):
    path = tmp_path / "roads.geojson"
    path.write_text('{"type":"Point"}', encoding="utf-8")

    async def run():
        with pytest.raises(ValueError):
            app = create_app(token="test", roads_path=str(path))
            async with app.router.lifespan_context(app):
                pytest.fail("Invalid map loaded")

    asyncio.run(run())

@pytest.mark.parametrize("line", [
    [], [[54, 36]], [[54, 36], [180.001, 36]], [[54, 36], [55, -90.001]],
    [[54, 36], [55, float("nan")]], [[54, 36], [float("inf"), 35]],
    [[54, 36], [10**400, 35]], [[54, 36], [True, 35]], [[54, 36], ["55", 35]],
    [[54, 36], [55]], [[54, 36], [55, 35, 10]], [[54, 36], None],
])
def test_invalid_road_coordinates_fail_startup(tmp_path, line):
    path = tmp_path / "roads.geojson"
    path.write_text(json.dumps({"type": "FeatureCollection", "features": [
        {"type": "Feature", "geometry": {"type": "LineString", "coordinates": line}},
    ]}), encoding="utf-8")

    async def run():
        app = create_app(token="test", roads_path=str(path))
        with pytest.raises(ValueError):
            async with app.router.lifespan_context(app):
                pytest.fail("Invalid road coordinates loaded")

    asyncio.run(run())


def test_road_map_has_shared_vertex_limit(tmp_path):
    path = tmp_path / "roads.geojson"
    path.write_text(json.dumps({"type": "FeatureCollection", "features": [
        {"type": "Feature", "geometry": {"type": "LineString", "coordinates": [[0, 0]] * n}}
        for n in (125_000, 125_001)
    ]}), encoding="utf-8")

    async def run():
        app = create_app(token="test", roads_path=str(path))
        with pytest.raises(ValueError, match="vertex"):
            async with app.router.lifespan_context(app):
                pytest.fail("Oversized road map loaded")

    asyncio.run(run())
