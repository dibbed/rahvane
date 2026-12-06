import json
import subprocess
import sys
from datetime import UTC, datetime

import pytest

from rahvane.mcp_import import import_summary
from rahvane.neshan import parse_directions
from rahvane.routing import Point, ProviderError, RouteRequest

NOW = datetime(2026, 12, 6, tzinfo=UTC)
REQUEST = RouteRequest(
    origin=Point(lat=36.84, lon=54.43),
    destination=Point(lat=36.85, lon=54.44),
)


@pytest.mark.parametrize(
    ("source", "payload", "bounds"),
    [
        ("balad", {"routes": [{"km": 2.9, "minutes": 4}]}, (240, 300)),
        ("neshan", {"mode": "car", "routes": [{"distance_km": 2.9, "duration_min": 4}]},
         (210, 270)),
    ],
)
def test_summary_preserves_precision_and_excludes_geometry(source, payload, bounds):
    result = import_summary(source, payload, NOW)
    route = result.estimates[0]
    assert route.duration_lower_s == bounds[0]
    assert route.duration_upper_exclusive_s == bounds[1]
    assert route.distance_reported_m == 2900
    assert route.distance_rounding_m == 100
    assert result.received_at == NOW
    assert result.source == source
    assert "geometry" not in route.model_dump()


@pytest.mark.parametrize("payload", [
    {"routes": [{"km": 0, "minutes": 4}]},
    {"routes": [{"km": 2.9, "minutes": 0}]},
    {"routes": [{"km": 2.9, "minutes": True}]},
    {"routes": [{"km": 2.9, "minutes": 4.5}]},
    {"routes": [{"km": 2.95, "minutes": 4}]},
    {"routes": []},
])
def test_bad_summary_rejected(payload):
    with pytest.raises(ValueError):
        import_summary("balad", payload, NOW)


def test_non_car_summary_rejected():
    with pytest.raises(ValueError):
        import_summary("neshan", {"mode": "walk", "routes": [
            {"distance_km": 1.0, "duration_min": 10},
        ]}, NOW)


def test_official_response_retains_geometry_and_exact_reported_values():
    payload = {"routes": [{
        "overview_polyline": {"points": "_iz_FozekIo}@o}@"},
        "legs": [{"distance": {"value": 2944}, "duration": {"value": 283}}],
    }], "neshan_links": {"web": "ignored"}}
    route, = parse_directions(payload, REQUEST, NOW)
    assert route.geometry == [(54.43, 36.84), (54.44, 36.85)]
    assert route.distance_m == 2944
    assert route.duration_s == 283
    assert route.received_at == NOW


def test_summary_cannot_be_parsed_as_full_route():
    with pytest.raises(ProviderError, match="invalid_response"):
        parse_directions({"routes": [{"distance_km": 2.9, "duration_min": 4}]}, REQUEST, NOW)


def test_offline_command(tmp_path):
    source = tmp_path / "response.json"
    source.write_text(json.dumps({"routes": [{"km": 2.9, "minutes": 4}]}))
    result = subprocess.run(
        [sys.executable, "-m", "scripts.import_mcp", "--source", "balad",
         "--input", str(source), "--received-at", "2026-12-06T12:00:00Z"],
        capture_output=True, text=True, check=True,
    )
    output = json.loads(result.stdout)
    assert output["estimates"][0]["duration_lower_s"] == 240
    assert "routes" not in output
