import pytest

from scripts.check_graph import qualify_routes


def payload(side="right", country="IR"):
    return {"code": "Ok", "routes": [{
        "distance": 1000, "duration": 120,
        "legs": [{"admins": [{"iso_3166_1": country}],
                  "steps": [{"driving_side": side, "maneuver": {"type": "depart"}},
                            {"driving_side": side, "maneuver": {"type": "arrive"}}]}],
    }]}


def test_qualified_country_and_side():
    assert qualify_routes(payload(), "IR", "right") == [
        {"distance_m": 1000, "duration_s": 120, "steps": 2}
    ]


@pytest.mark.parametrize("side,country", [("left", "IR"), ("right", ""), ("right", "GB")])
def test_unqualified_metadata_rejected(side, country):
    with pytest.raises(ValueError):
        qualify_routes(payload(side, country), "IR", "right")


def test_missing_steps_rejected():
    data = payload()
    data["routes"][0]["legs"][0]["steps"] = []
    with pytest.raises(ValueError):
        qualify_routes(data, "IR", "right")
