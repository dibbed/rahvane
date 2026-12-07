from datetime import UTC, datetime, timedelta

import pytest

from rahvane.edge_overlap import EdgeSpan, MatchedRoute
from rahvane.traffic import EdgeObservation, TrafficSnapshot, assess_traffic

NOW = datetime(2026, 12, 7, 12, tzinfo=UTC)


def observation(edge_id, *, speed=10, state="speed_observation", length=100, age=60):
    return EdgeObservation(
        edge_id=edge_id, length_m=length, speed_mps=speed, state=state,
        observed_at=NOW - timedelta(seconds=age), valid_until=NOW + timedelta(minutes=5),
    )


def snapshot(*observations, graph="test-graph"):
    return TrafficSnapshot(graph_id=graph, source="synthetic", observations=observations)


def route(*edges):
    return MatchedRoute(graph_id="test-graph", edges=edges)


def test_fresh_directed_edge_speeds_include_partial_and_repeated_traversal():
    path = route(EdgeSpan(edge_id=1, length_m=100, start=0.5),
                 EdgeSpan(edge_id=2, length_m=100),
                 EdgeSpan(edge_id=1, length_m=100, end=0.5))
    result = assess_traffic(path, snapshot(observation(1), observation(2, speed=20)), now=NOW)
    assert result.status == "complete_estimate"
    assert result.route_m == result.covered_m == 200
    assert result.complete_eta_s == 15
    assert result.covered_duration_s == 15


def test_missing_stale_future_or_mismatched_data_never_invents_full_eta():
    path = route(*(EdgeSpan(edge_id=i, length_m=100) for i in range(1, 6)))
    feed = snapshot(observation(1), observation(2, age=901),
                    observation(3, age=-30), observation(4, length=101))
    result = assess_traffic(path, feed, now=NOW)
    assert result.status == "partial_estimate"
    assert result.covered_m == 100
    assert result.stale_m == 200
    assert result.unmatched_m == 200
    assert result.complete_eta_s is None


def test_reported_closure_is_not_zero_speed_or_a_confirmed_road_state():
    path = route(EdgeSpan(edge_id=1, length_m=100))
    result = assess_traffic(
        path, snapshot(observation(1, speed=None, state="reported_closure")), now=NOW,
    )
    assert result.status == "reported_closure"
    assert result.closure_m == 100
    assert result.complete_eta_s is None


def test_wrong_graph_or_opposite_direction_remains_unknown():
    path = route(EdgeSpan(edge_id=1, length_m=100))
    assert assess_traffic(path, snapshot(observation(1), graph="other"), now=NOW).status == "unknown"
    assert assess_traffic(path, snapshot(observation(2)), now=NOW).status == "unknown"


def test_invalid_or_duplicate_observations_are_rejected():
    with pytest.raises(ValueError):
        observation(1, speed=0)
    with pytest.raises(ValueError):
        observation(1, speed=1e-300)
    with pytest.raises(ValueError):
        observation(1, speed=10, state="reported_closure")
    with pytest.raises(ValueError):
        snapshot(observation(1), observation(1))
