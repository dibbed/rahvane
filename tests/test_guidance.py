import asyncio
import json

import httpx
import pytest

from rahvane.routing import Router, RouteRequest, Valhalla

ORIGIN = {"lat": 36.84, "lon": 54.43}
DESTINATION = {"lat": 36.85, "lon": 54.44}


def payload(side="right", country="IR"):
    return {"code": "Ok", "routes": [{
        "distance": 1700, "duration": 180,
        "geometry": {"type": "LineString", "coordinates": [[54.43, 36.84], [54.44, 36.85]]},
        "legs": [{"admins": [{"iso_3166_1": country}], "steps": [
            {"distance": 1700, "duration": 180, "name": "خیابان",
             "driving_side": side, "maneuver": {"type": "depart", "location": [54.43, 36.84]}},
            {"distance": 0, "duration": 0, "name": "",
             "driving_side": side, "maneuver": {"type": "arrive", "location": [54.44, 36.85]}},
        ]}],
    }]}


async def fetch(data, *, include=True, country="IR"):
    def handle(request):
        assert json.loads(request.content)["steps"] is (include and country == "IR")
        return httpx.Response(200, json=data)

    async with httpx.AsyncClient(transport=httpx.MockTransport(handle)) as client:
        return await Router([Valhalla(client, "http://local", guidance_country=country)]).route(
            RouteRequest(origin=ORIGIN, destination=DESTINATION, include_guidance=include)
        )


def test_qualified_preview_retains_engine_maneuvers():
    result = asyncio.run(fetch(payload()))
    route = result.routes[0]
    assert route.guidance.country == "IR"
    assert route.guidance.driving_side == "right"
    assert [step.kind for step in route.guidance.steps] == ["depart", "arrive"]
    assert route.guidance.steps[0].location == (54.43, 36.84)
    assert route.guidance.steps[0].road_name == "خیابان"
    assert route.duration_s == 180


@pytest.mark.parametrize(("side", "country"), [("left", "IR"), ("right", "GB"), ("right", "")])
def test_bad_admin_metadata_does_not_expose_maneuvers(side, country):
    result = asyncio.run(fetch(payload(side, country)))
    assert result.routes[0].guidance is None
    assert result.providers[0].status == "ok"


@pytest.mark.parametrize(("include", "country"), [(False, "IR"), (True, None)])
def test_preview_is_opt_in_and_operator_configured(include, country):
    result = asyncio.run(fetch(payload(), include=include, country=country))
    assert result.routes[0].guidance is None


def test_invalid_maneuver_location_keeps_planner_available():
    data = payload()
    data["routes"][0]["legs"][0]["steps"][1]["maneuver"]["location"] = [54.9, 36.9]
    result = asyncio.run(fetch(data))
    assert result.routes[0].guidance is None
