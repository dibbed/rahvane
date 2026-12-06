from datetime import UTC, datetime

from rahvane.ranking import rank_routes
from rahvane.routing import Route


def route(provider, duration, distance, geometry=None):
    return Route(
        provider=provider,
        duration_s=duration,
        distance_m=distance,
        geometry=geometry or [(54.43, 36.84), (54.44, 36.85)],
        received_at=datetime.now(UTC),
    )


def test_raw_eta_baseline_is_explicit():
    result = rank_routes([route("first", 120, 2000), route("second", 110, 3000)], 0)
    assert [item.route_index for item in result.scores] == [1, 0]
    assert result.scores[0].cost_s == 110
    assert result.policy == "reported_eta_plus_distance_penalty"


def test_distance_preference_changes_cost_in_seconds():
    result = rank_routes([route("first", 120, 2000), route("second", 110, 3000)], 20)
    assert [item.route_index for item in result.scores] == [0, 1]
    assert result.scores[0].distance_penalty_s == 40
    assert result.scores[0].cost_s == 160


def test_exact_geometry_groups_preserve_sources_and_direction():
    same = [(54.43, 36.84), (54.44, 36.85)]
    routes = [
        route("first", 120, 2000, same),
        route("second", 130, 2000, same),
        route("third", 140, 2000, list(reversed(same))),
        route("fourth", 125, 2000, [(54.4301, 36.84), (54.4401, 36.85)]),
    ]
    result = rank_routes(routes, 0)
    assert result.identical_geometry_groups == [[0, 1]]
    assert len(result.scores) == 4
