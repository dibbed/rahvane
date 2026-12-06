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
