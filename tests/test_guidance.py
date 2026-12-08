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


def anchored_payload():
    data = payload()
    route = data["routes"][0]
    a, b = route["geometry"]["coordinates"]
    middle = [54.435, 36.845]
    route["geometry"]["coordinates"] = [a, a, middle, b]
    depart, arrive = route["legs"][0]["steps"]
    depart["geometry"] = {"type": "LineString", "coordinates": [a, middle]}
    turn = {
        "distance": 800, "duration": 80, "name": "",
        "driving_side": "right",
        "maneuver": {"type": "turn", "modifier": "right", "location": middle},
        "geometry": {"type": "LineString", "coordinates": [middle, b]},
    }
    arrive["geometry"] = {"type": "LineString", "coordinates": [b, b]}
    route["legs"][0]["steps"] = [depart, turn, arrive]
    return data


def test_step_shapes_anchor_to_original_route_indices():
    route = asyncio.run(fetch(anchored_payload())).routes[0]
    assert [step.shape_index for step in route.guidance.steps] == [0, 2, 3]


@pytest.mark.parametrize("damage", ["wrong_shape", "missing_shape", "wrong_location"])
def test_unmatched_steps_have_no_progress_anchors(damage):
    data = anchored_payload()
    step = data["routes"][0]["legs"][0]["steps"][1]
    if damage == "wrong_shape":
        step["geometry"]["coordinates"].insert(1, [54.436, 36.846])
    elif damage == "missing_shape":
        del step["geometry"]
    else:
        step["maneuver"]["location"] = [54.436, 36.846]
    route = asyncio.run(fetch(data)).routes[0]
    assert route.guidance is not None
    assert all(step.shape_index is None for step in route.guidance.steps)


def test_terminal_duplicate_preserves_last_index():
    data = anchored_payload()
    geometry = data["routes"][0]["geometry"]["coordinates"]
    geometry.append(geometry[-1])
    route = asyncio.run(fetch(data)).routes[0]
    assert [step.shape_index for step in route.guidance.steps] == [0, 2, 4]


@pytest.mark.parametrize("damage", ["boolean", "truncated", "zero_span", "wrong_type"])
def test_invalid_step_geometry_retains_preview_without_anchors(damage):
    data = anchored_payload()
    steps = data["routes"][0]["legs"][0]["steps"]
    if damage == "boolean":
        steps[1]["geometry"]["coordinates"][0] = [True, 36.845]
    elif damage == "truncated":
        steps[1]["geometry"]["coordinates"].pop()
    elif damage == "zero_span":
        steps[0]["geometry"]["coordinates"] = [steps[0]["maneuver"]["location"]]
    else:
        steps[1]["geometry"]["type"] = "Point"
    route = asyncio.run(fetch(data)).routes[0]
    assert route.guidance is not None
    assert all(step.shape_index is None for step in route.guidance.steps)
