from datetime import UTC, datetime, timedelta

import pytest

from rahvane import evaluation

CUTOFF = datetime(2026, 1, 10, tzinfo=UTC)


def observation(trip, day, predicted, actual, provider="valhalla"):
    departure = CUTOFF + timedelta(days=day)
    return evaluation.Observation(
        trip_id=trip,
        provider=provider,
        predicted_at=departure,
        completed_at=departure + timedelta(seconds=actual),
        predicted_s=predicted,
        actual_s=actual,
    )


def test_temporal_holdout_and_paired_metrics():
    rows = [
        observation("a", -3, 100, 120),
        observation("b", -2, 200, 240),
        observation("c", 1, 100, 130),
        observation("d", 2, 200, 250),
    ]
    report = evaluation.evaluate(rows, CUTOFF, min_train=2)
    result = report.providers[0]
    assert result.training_count == 2
    assert result.holdout_count == 2
    assert result.bias_s == 30
    assert result.baseline.mae_s == 40
    assert result.baseline.mean_signed_error_s == 40
    assert result.baseline.rmse_s == pytest.approx((1700) ** 0.5)
    assert result.baseline.median_absolute_error_s == 40
    assert result.baseline.p90_absolute_error_s == 50
    assert result.corrected.mae_s == 10
    assert result.corrected.mean_signed_error_s == 10


def test_cold_start_does_not_invent_bias():
    report = evaluation.evaluate([observation("a", 1, 100, 130)], CUTOFF)
    result = report.providers[0]
    assert result.training_count == 0
    assert result.bias_s is None
    assert result.corrected is None
    assert result.baseline.mae_s == 30


def test_training_only_and_empty_data():
    report = evaluation.evaluate([observation("a", -1, 100, 120)], CUTOFF, min_train=1)
    assert report.providers[0].baseline is None
    assert report.providers[0].corrected is None
    assert evaluation.evaluate([], CUTOFF).providers == []


def test_crossing_cutoff_cannot_train():
    departure = CUTOFF - timedelta(seconds=60)
    crossing = evaluation.Observation(
        trip_id="crossing",
        provider="valhalla",
        predicted_at=departure,
        completed_at=departure + timedelta(seconds=120),
        predicted_s=100,
        actual_s=120,
    )
    report = evaluation.evaluate([crossing], CUTOFF, min_train=1)
    assert report.excluded_crossing_count == 1
    assert report.providers[0].training_count == 0
    assert report.providers[0].bias_s is None


def test_duplicate_trip_provider_rejected():
    row = observation("a", -1, 100, 120)
    with pytest.raises(ValueError, match="Duplicate"):
        evaluation.evaluate([row, row], CUTOFF)


def test_same_trip_cannot_cross_splits():
    rows = [
        observation("a", -1, 100, 120),
        observation("a", 1, 100, 120, provider="other"),
    ]
    with pytest.raises(ValueError, match="Trip"):
        evaluation.evaluate(rows, CUTOFF)


def test_providers_are_not_pooled():
    rows = [
        observation("a", -1, 100, 120),
        observation("a", -1, 200, 120, provider="other"),
        observation("b", 1, 100, 130),
        observation("b", 1, 200, 130, provider="other"),
    ]
    report = evaluation.evaluate(rows, CUTOFF, min_train=1)
    assert {r.provider: r.bias_s for r in report.providers} == {"valhalla": 20, "other": -80}


@pytest.mark.parametrize("value", [0, -1, float("nan"), float("inf")])
def test_invalid_duration(value):
    with pytest.raises(ValueError):
        observation("a", -1, value, 120)


def test_utc_cutoff_required():
    with pytest.raises(ValueError):
        evaluation.evaluate([], datetime(2026, 1, 10))


def test_correction_cannot_produce_nonpositive_eta():
    rows = [observation("a", -1, 200, 10), observation("b", 1, 50, 20)]
    result = evaluation.evaluate(rows, CUTOFF, min_train=1).providers[0]
    assert result.bias_s == -190
    assert result.corrected.mean_signed_error_s == 19


def test_holdout_values_do_not_change_fitted_bias():
    train = observation("a", -1, 100, 120)
    low = observation("b", 1, 100, 10)
    high = observation("b", 1, 100, 10000)
    assert evaluation.evaluate([train, low], CUTOFF, 1).providers[0].bias_s == 20
    assert evaluation.evaluate([train, high], CUTOFF, 1).providers[0].bias_s == 20


def test_paired_bootstrap_estimates_gain_on_the_same_holdout():
    rows = [observation("train", -1, 100, 120)] + [
        observation(f"test-{i}", i + 1, 100, 130) for i in range(20)
    ]
    first = evaluation.evaluate(rows, CUTOFF, 1, bootstrap_samples=200).providers[0]
    second = evaluation.evaluate(rows, CUTOFF, 1, bootstrap_samples=200).providers[0]
    assert first.paired_gain == second.paired_gain
    assert first.paired_gain.mean_s == 20
    assert first.paired_gain.lower_s == 20
    assert first.paired_gain.upper_s == 20
    assert first.paired_gain.count == 20


def test_bootstrap_is_opt_in_and_small_holdouts_have_no_interval():
    rows = [observation("train", -1, 100, 120)] + [
        observation(f"test-{i}", i + 1, 100, 130) for i in range(19)
    ]
    assert evaluation.evaluate(rows, CUTOFF, 1, bootstrap_samples=200).providers[0].paired_gain is None
    rows.append(observation("extra", 21, 100, 130))
    assert evaluation.evaluate(rows, CUTOFF, 1).providers[0].paired_gain is None
    assert evaluation.evaluate(rows, CUTOFF, 20, bootstrap_samples=200).providers[0].paired_gain is None


def test_bootstrap_can_report_worse_predictions():
    rows = [observation("train", -1, 100, 120)] + [
        observation(f"test-{i}", i + 1, 100, 100) for i in range(20)
    ]
    gain = evaluation.evaluate(rows, CUTOFF, 1, bootstrap_samples=200).providers[0].paired_gain
    assert gain.mean_s == gain.lower_s == gain.upper_s == -20


@pytest.mark.parametrize("samples", [-1, 199, 2001])
def test_bootstrap_work_is_bounded(samples):
    with pytest.raises(ValueError):
        evaluation.evaluate([], CUTOFF, bootstrap_samples=samples)


def test_provider_comparison_uses_only_consistent_shared_holdout_trips():
    rows = [
        observation("shared", 1, 100, 140),
        observation("shared", 1, 130, 140, provider="other"),
        observation("left-only", 2, 100, 300),
        observation("right-only", 2, 100, 100, provider="other"),
        observation("inconsistent", 3, 100, 140),
        observation("inconsistent", 3, 100, 150, provider="other"),
        observation("training", -1, 100, 120),
        observation("training", -1, 100, 120, provider="other"),
    ]
    report = evaluation.evaluate(rows, CUTOFF, compare_providers=("valhalla", "other"))
    comparison = report.provider_comparison
    assert comparison.left_provider == "valhalla"
    assert comparison.right_provider == "other"
    assert comparison.matched_count == 1
    assert comparison.left_only_count == 1
    assert comparison.right_only_count == 1
    assert comparison.inconsistent_count == 1
    assert comparison.left_baseline.mae_s == 40
    assert comparison.right_baseline.mae_s == 10
    assert comparison.mae_gain_s == 30
    assert comparison.paired_gain is None
    assert evaluation.evaluate(rows, CUTOFF).provider_comparison is None


def test_provider_comparison_omits_inference_without_shared_trips():
    rows = [observation("left", 1, 100, 120), observation("right", 1, 100, 120, "other")]
    result = evaluation.evaluate(rows, CUTOFF, compare_providers=("valhalla", "other")).provider_comparison
    assert result.matched_count == 0
    assert result.left_baseline is None
    assert result.right_baseline is None
    assert result.mae_gain_s is None
    assert result.paired_gain is None


def test_provider_comparison_bootstrap_is_paired_and_ordered():
    rows = []
    for i in range(20):
        rows.extend([observation(str(i), 1, 100, 130), observation(str(i), 1, 120, 130, "other")])
    result = evaluation.evaluate(
        rows, CUTOFF, compare_providers=("valhalla", "other"), bootstrap_samples=200
    ).provider_comparison
    assert result.mae_gain_s == 20
    assert result.paired_gain.mean_s == result.paired_gain.lower_s == result.paired_gain.upper_s == 20
    assert result.paired_gain.count == 20


@pytest.mark.parametrize("pair", [("valhalla", "valhalla"), ("valhalla", "missing")])
def test_invalid_provider_comparison_rejected(pair):
    rows = [observation("a", 1, 100, 120)]
    with pytest.raises(ValueError):
        evaluation.evaluate(rows, CUTOFF, compare_providers=pair)


def test_provider_comparison_excludes_different_prediction_times():
    a = observation("shared", 1, 100, 140)
    b = observation("shared", 1, 110, 140, "other").model_copy(
        update={"predicted_at": a.predicted_at - timedelta(seconds=1)}
    )
    comparison = evaluation.evaluate(
        [a, b], CUTOFF, compare_providers=("valhalla", "other")
    ).provider_comparison
    assert comparison.matched_count == 0
    assert comparison.inconsistent_count == 1


def test_shared_eta_baselines_are_computed_per_trip_not_from_aggregate_errors():
    rows = [
        observation("a", 1, 80, 100),
        observation("a", 1, 120, 100, "other"),
        observation("b", 2, 140, 100),
        observation("b", 2, 100, 100, "other"),
        observation("unmatched", 3, 10, 500),
        observation("inconsistent", 4, 100, 120),
        observation("inconsistent", 4, 100, 130, "other"),
    ]
    comparison = evaluation.evaluate(
        rows, CUTOFF, compare_providers=("valhalla", "other")
    ).provider_comparison
    assert comparison.matched_count == 2
    assert comparison.average_eta_baseline.count == 2
    assert comparison.average_eta_baseline.mae_s == 10
    assert comparison.average_eta_baseline.mean_signed_error_s == -10
    assert comparison.lowest_eta_baseline.mae_s == 10
    assert comparison.lowest_eta_baseline.mean_signed_error_s == 10
    assert comparison.left_baseline.mae_s == 30
    assert comparison.right_baseline.mae_s == 10


def test_shared_eta_baselines_are_null_without_comparable_trips():
    rows = [observation("a", 1, 100, 120), observation("b", 1, 100, 120, "other")]
    result = evaluation.evaluate(
        rows, CUTOFF, compare_providers=("valhalla", "other")
    ).provider_comparison
    assert result.average_eta_baseline is None
    assert result.lowest_eta_baseline is None


def test_recent_training_window_is_frozen_at_cutoff_and_compares_same_holdout():
    rows = [
        observation("old-a", -90, 100, 200),
        observation("old-b", -89, 100, 200),
        observation("old-c", -88, 100, 200),
        observation("recent-a", -2, 100, 120),
        observation("recent-b", -1, 100, 120),
        observation("test-a", 1, 100, 130),
        observation("test-b", 2, 100, 130),
    ]
    result = evaluation.evaluate(rows, CUTOFF, 2, recent_days=7).providers[0]
    assert result.bias_s == 100
    assert result.recent.training_count == 2
    assert result.recent.bias_s == 20
    assert result.recent.corrected.mae_s == 10
    assert result.recent.corrected.count == result.corrected.count == 2
    assert result.recent.mae_gain_vs_global_s == 60
    assert result.recent.paired_gain_vs_global is None


def test_recent_training_window_omits_estimates_if_data_insufficient():
    rows = [observation("old", -90, 100, 120), observation("test", 1, 100, 130)]
    result = evaluation.evaluate(rows, CUTOFF, 1, recent_days=7).providers[0]
    assert result.recent.training_count == 0
    assert result.recent.bias_s is None
    assert result.recent.corrected is None
    assert result.recent.mae_gain_vs_global_s is None
    assert result.recent.paired_gain_vs_global is None
    assert evaluation.evaluate(rows, CUTOFF, 1).providers[0].recent is None


@pytest.mark.parametrize("days", [0, -1, 366, True, 1.5])
def test_recent_training_window_is_bounded(days):
    with pytest.raises(ValueError):
        evaluation.evaluate([], CUTOFF, recent_days=days)


def test_recent_window_does_not_pool_providers_or_learn_from_holdout():
    rows = [
        observation("a", -1, 100, 120),
        observation("b", -1, 100, 90, "other"),
        observation("c", 1, 100, 900),
        observation("d", 1, 100, 900, "other"),
    ]
    result = evaluation.evaluate(rows, CUTOFF, 1, recent_days=7)
    assert {r.provider: r.recent.bias_s for r in result.providers} == {"valhalla": 20, "other": -10}


def test_recent_window_paired_gain_reports_deterioration():
    rows = [
        observation("old-a", -90, 100, 120),
        observation("old-b", -89, 100, 120),
        observation("old-c", -88, 100, 120),
        observation("recent-a", -2, 100, 180),
        observation("recent-b", -1, 100, 180),
    ] + [observation(f"test-{i}", i + 1, 100, 120) for i in range(20)]
    recent = evaluation.evaluate(
        rows, CUTOFF, 2, recent_days=7, bootstrap_samples=200
    ).providers[0].recent
    assert recent.mae_gain_vs_global_s == -60
    assert recent.paired_gain_vs_global.count == 20
    assert recent.paired_gain_vs_global.mean_s == -60
    assert recent.paired_gain_vs_global.lower_s == -60
    assert recent.paired_gain_vs_global.upper_s == -60


def test_recent_window_training_only_has_no_holdout_metrics():
    row = observation("a", -1, 100, 120)
    recent = evaluation.evaluate([row], CUTOFF, 1, recent_days=7).providers[0].recent
    assert recent.bias_s == 20
    assert recent.corrected is None
    assert recent.mae_gain_vs_global_s is None

def test_interval_uses_disjoint_fit_calibration_and_holdout():
    rows = [observation(f"fit-{i}", -40, 100, 120) for i in range(20)]
    rows += [observation(f"cal-{i}", -5, 100, 120 + i) for i in range(20)]
    rows += [observation("test-covered", 1, 100, 137), observation("test-missed", 2, 100, 150)]
    result = evaluation.evaluate(rows, CUTOFF, interval_calibration_days=7).providers[0].interval
    assert result.fit_count == 20
    assert result.calibration_count == 20
    assert result.bias_s == 20
    assert result.radius_s == 18
    assert result.holdout_count == 2
    assert result.coverage == 0.5
    assert result.mean_width_s == 36


def test_interval_never_estimates_from_insufficient_calibration_data():
    rows = [observation(f"fit-{i}", -40, 100, 120) for i in range(20)]
    rows += [observation("cal", -5, 100, 150), observation("test", 1, 100, 150)]
    result = evaluation.evaluate(rows, CUTOFF, interval_calibration_days=7).providers[0].interval
    assert result.calibration_count == 1
    assert result.radius_s is None
    assert result.coverage is None
    assert evaluation.evaluate(rows, CUTOFF).providers[0].interval is None


def test_interval_excludes_trips_crossing_fit_cutoff():
    departure = CUTOFF - timedelta(days=7, seconds=30)
    row = evaluation.Observation(trip_id="crossing", provider="valhalla",
                                 predicted_at=departure, completed_at=departure + timedelta(seconds=60),
                                 predicted_s=60, actual_s=60)
    result = evaluation.evaluate([row], CUTOFF, interval_calibration_days=7).providers[0].interval
    assert result.fit_count == result.calibration_count == 0
    assert result.crossing_count == 1

def test_provider_reliability_uses_paired_training_not_unmatched_or_holdout():
    rows = []
    for i in range(20):
        rows += [observation(f"train-{i}", -2, 100, 120),
                 observation(f"train-{i}", -2, 60, 120, "other")]
    rows += [observation("unpaired", -2, 1, 2000),
             observation("test", 1, 100, 500),
             observation("test", 1, 490, 500, "other")]
    comparison = evaluation.evaluate(rows, CUTOFF, compare_providers=("valhalla", "other")).provider_comparison
    assert comparison.reliability.matched_count == 20
    assert comparison.reliability.left_training.mae_s == 20
    assert comparison.reliability.right_training.mae_s == 60
    assert comparison.reliability.left_only_count == 1
    assert comparison.left_baseline.mae_s == 400
    assert comparison.right_baseline.mae_s == 10


def test_reliability_reports_insufficient_paired_training_without_weights():
    rows = [observation("train", -2, 100, 120), observation("train", -2, 100, 120, "other")]
    comparison = evaluation.evaluate(rows, CUTOFF, compare_providers=("valhalla", "other")).provider_comparison
    assert comparison.reliability.matched_count == 1
    assert comparison.reliability.sufficient is False
    assert comparison.reliability.left_training.mae_s == 20


def test_reliability_recent_window_excludes_old_pairs():
    rows = [observation("old", -90, 100, 500), observation("old", -90, 500, 500, "other"),
            observation("recent", -2, 100, 120), observation("recent", -2, 60, 120, "other")]
    comparison = evaluation.evaluate(
        rows, CUTOFF, compare_providers=("valhalla", "other"), recent_days=7
    ).provider_comparison
    assert comparison.reliability.window_days == 7
    assert comparison.reliability.matched_count == 1
    assert comparison.reliability.left_training.mae_s == 20
    assert comparison.reliability.right_training.mae_s == 60

def test_weighted_eta_uses_only_training_reliability():
    rows = []
    for i in range(20):
        rows += [observation(f"train-{i}", -2, 100, 120),
                 observation(f"train-{i}", -2, 60, 120, "other")]
    rows += [observation("test", 1, 100, 120), observation("test", 1, 60, 120, "other")]
    result = evaluation.evaluate(
        rows, CUTOFF, compare_providers=("valhalla", "other"), weighted_eta=True
    ).provider_comparison
    assert result.weighted.left_weight == pytest.approx(90 / 140)
    assert result.weighted.right_weight == pytest.approx(50 / 140)
    assert result.weighted.metrics.mae_s == pytest.approx(120 - (100 * 90 + 60 * 50) / 140)
    assert result.weighted.mae_gain_vs_average_s == pytest.approx(40 - result.weighted.metrics.mae_s)


def test_weighted_eta_clips_extreme_weights_and_skips_cold_start():
    rows = []
    for i in range(20):
        rows += [observation(f"train-{i}", -2, 100, 100),
                 observation(f"train-{i}", -2, 10000, 100, "other")]
    result = evaluation.evaluate(
        rows, CUTOFF, compare_providers=("valhalla", "other"), weighted_eta=True
    ).provider_comparison
    assert result.weighted.left_weight == 0.8
    assert result.weighted.metrics is None
    cold = evaluation.evaluate(
        rows[:2], CUTOFF, compare_providers=("valhalla", "other"), weighted_eta=True
    ).provider_comparison
    assert cold.weighted.left_weight is None
    assert cold.weighted.metrics is None
    assert evaluation.evaluate(rows, CUTOFF, compare_providers=("valhalla", "other")).provider_comparison.weighted is None


def test_weighted_eta_requires_explicit_provider_pair():
    with pytest.raises(ValueError):
        evaluation.evaluate([], CUTOFF, weighted_eta=True)


def test_provenance_filter_excludes_other_rows_from_fit_and_holdout():
    rows = [
        observation('issued-train', -1, 100, 120).model_copy(update={'prediction_source': 'server_issued'}),
        observation('issued-test', 1, 100, 140).model_copy(update={'prediction_source': 'server_issued'}),
        observation('reported-train', -1, 100, 400).model_copy(update={'prediction_source': 'client_reported'}),
        observation('unknown-test', 1, 100, 900),
    ]
    report = evaluation.evaluate(rows, CUTOFF, 1, prediction_source='server_issued')
    assert report.prediction_source_filter == 'server_issued'
    assert report.prediction_source_counts == {'server_issued': 2, 'client_reported': 1, 'unverified': 1}
    assert report.excluded_source_count == 2
    result = report.providers[0]
    assert result.training_count == result.holdout_count == 1
    assert result.bias_s == 20
    assert result.baseline.mae_s == 40
    assert result.corrected.mae_s == 20


def test_provenance_filter_does_not_hide_duplicates_or_invent_samples():
    row = observation('duplicate', -1, 100, 120)
    with pytest.raises(ValueError):
        evaluation.evaluate([row, row], CUTOFF, prediction_source='server_issued')
    result = evaluation.evaluate([row], CUTOFF, prediction_source='server_issued')
    assert result.providers == []
    assert result.excluded_source_count == 1
    with pytest.raises(ValueError):
        evaluation.evaluate([row], CUTOFF, prediction_source='unknown')
