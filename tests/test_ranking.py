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

def test_shadow_ranking_uses_calibration_without_changing_live_ranking():
    from datetime import timedelta

    from rahvane.evaluation import EvaluationReport, IntervalEvaluation, ProviderEvaluation
    from rahvane.ranking import rank_shadow_routes

    candidates = [route("first", 120, 2000), route("second", 110, 2000)]
    cutoff = candidates[0].received_at - timedelta(days=1)
    profiles = [
        ProviderEvaluation(provider=name, training_count=40, holdout_count=20, bias_s=None,
                           baseline=None, corrected=None, interval=IntervalEvaluation(
                               fit_count=20, calibration_count=20, crossing_count=0, holdout_count=20,
                               bias_s=bias, radius_s=radius))
        for name, bias, radius in [("first", 0, 10), ("second", 30, 30)]
    ]
    report = EvaluationReport(cutoff=cutoff, min_train=20, excluded_crossing_count=0, providers=profiles)
    shadow = rank_shadow_routes(candidates, report, 10, uncertainty_weight=0.5)
    assert shadow.mode == "calibrated"
    assert shadow.scores[0].route_index == 0
    assert shadow.scores[0].calibrated_eta_s == 120
    assert shadow.scores[0].uncertainty_penalty_s == 5
    assert shadow.scores[0].cost_s == 145
    assert rank_routes(candidates, 10).scores[0].route_index == 1
    assert rank_shadow_routes(candidates, report.model_copy(update={"providers": profiles[:1]}), 10,
                              uncertainty_weight=0.5).mode == "baseline"
    future = report.model_copy(update={"cutoff": candidates[0].received_at + timedelta(days=1)})
    assert rank_shadow_routes(candidates, future, 10, uncertainty_weight=0.5).mode == "baseline"


def test_shadow_ranking_rejects_nonfinite_or_stale_profiles():
    from datetime import timedelta

    from rahvane.evaluation import EvaluationReport, IntervalEvaluation, ProviderEvaluation
    from rahvane.ranking import rank_shadow_routes

    candidates = [route("first", 120, 2000)]
    cutoff = candidates[0].received_at - timedelta(days=31)
    profile = ProviderEvaluation(provider="first", training_count=40, holdout_count=20,
                                 bias_s=None, baseline=None, corrected=None, interval=IntervalEvaluation(
                                     fit_count=20, calibration_count=20, crossing_count=0, holdout_count=20,
                                     bias_s=0, radius_s=10))
    report = EvaluationReport(cutoff=cutoff, min_train=20, excluded_crossing_count=0, providers=[profile])
    assert rank_shadow_routes(candidates, report, 0).mode == "baseline"
    profile.interval.radius_s = float("nan")
    report.cutoff = candidates[0].received_at - timedelta(days=1)
    assert rank_shadow_routes(candidates, report, 0).mode == "baseline"
