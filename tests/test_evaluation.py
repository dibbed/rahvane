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
