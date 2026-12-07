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


def test_selection_explains_distance_tradeoff():
    ranking = rank_routes([route("first", 120, 2000), route("second", 110, 3000)], 20)
    assert ranking.selection.route_index == 0
    assert ranking.selection.runner_up_index == 1
    assert ranking.selection.cost_margin_s == 10
    assert ranking.selection.reason == "distance_preference_tradeoff"


def test_selection_explains_equal_cost_without_confidence_claim():
    ranking = rank_routes([route("first", 120, 2000), route("second", 120, 2000)], 0)
    assert ranking.selection.reason == "input_order_tiebreak"
    assert ranking.selection.cost_margin_s == 0
    assert ranking.selection.route_index == 0


def test_selection_handles_single_and_no_candidates():
    single = rank_routes([route("first", 120, 2000)], 0).selection
    assert single.reason == "only_candidate"
    assert single.runner_up_index is None
    assert single.cost_margin_s is None
    assert rank_routes([], 0).selection is None


def test_selection_explains_lowest_reported_eta():
    ranking = rank_routes([route("first", 120, 2000), route("second", 110, 3000)], 0)
    assert ranking.selection.route_index == 1
    assert ranking.selection.reason == "lowest_cost"
    assert ranking.selection.cost_margin_s == 10
