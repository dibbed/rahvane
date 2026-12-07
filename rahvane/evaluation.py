from collections import defaultdict
from datetime import datetime, timedelta
from math import ceil, sqrt
from random import Random
from statistics import mean, median
from typing import Annotated, Literal

from pydantic import AwareDatetime, BaseModel, ConfigDict, Field, model_validator

PredictionSource = Literal["unverified", "client_reported", "server_issued"]
Duration = Annotated[float, Field(gt=0, le=604800, strict=True)]
MAX_OBSERVATIONS = 10_000
MIN_BOOTSTRAP_HOLDOUT = 20


class Observation(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True, allow_inf_nan=False)
    trip_id: str = Field(min_length=1, max_length=128)
    provider: str = Field(min_length=1, max_length=64)
    predicted_at: AwareDatetime
    completed_at: AwareDatetime
    predicted_s: Duration
    actual_s: Duration
    prediction_source: PredictionSource = "unverified"

    @model_validator(mode="after")
    def check_time_order(self):
        if self.completed_at <= self.predicted_at:
            raise ValueError("Completion must follow prediction")
        return self


class ErrorMetrics(BaseModel):
    count: int
    mae_s: float
    median_absolute_error_s: float
    rmse_s: float
    mean_signed_error_s: float
    p90_absolute_error_s: float


class PairedGain(BaseModel):
    count: int
    samples: int
    mean_s: float
    lower_s: float
    upper_s: float


class RecentEvaluation(BaseModel):
    window_days: int
    training_count: int
    bias_s: float | None
    corrected: ErrorMetrics | None
    mae_gain_vs_global_s: float | None
    paired_gain_vs_global: PairedGain | None


class IntervalEvaluation(BaseModel):
    fit_count: int
    calibration_count: int
    crossing_count: int
    holdout_count: int
    nominal_coverage: Literal[0.9] = 0.9
    bias_s: float | None = None
    radius_s: float | None = None
    coverage: float | None = None
    mean_width_s: float | None = None
    center_metrics: ErrorMetrics | None = None


class ProviderEvaluation(BaseModel):
    provider: str
    training_count: int
    holdout_count: int
    bias_s: float | None
    baseline: ErrorMetrics | None
    corrected: ErrorMetrics | None
    paired_gain: PairedGain | None = None
    recent: RecentEvaluation | None = None
    interval: IntervalEvaluation | None = None


class ProviderReliability(BaseModel):
    window_days: int | None
    matched_count: int
    left_only_count: int
    right_only_count: int
    inconsistent_count: int
    sufficient: bool
    left_training: ErrorMetrics | None
    right_training: ErrorMetrics | None
    paired_gain: PairedGain | None


class WeightedEvaluation(BaseModel):
    left_weight: float | None = None
    right_weight: float | None = None
    metrics: ErrorMetrics | None = None
    mae_gain_vs_average_s: float | None = None
    paired_gain_vs_average: PairedGain | None = None


class ProviderComparison(BaseModel):
    left_provider: str
    right_provider: str
    matched_count: int
    left_only_count: int
    right_only_count: int
    inconsistent_count: int
    left_baseline: ErrorMetrics | None
    right_baseline: ErrorMetrics | None
    reliability: ProviderReliability | None = None
    weighted: WeightedEvaluation | None = None
    average_eta_baseline: ErrorMetrics | None
    lowest_eta_baseline: ErrorMetrics | None
    mae_gain_s: float | None
    paired_gain: PairedGain | None


class EvaluationReport(BaseModel):
    cutoff: AwareDatetime
    min_train: int
    excluded_crossing_count: int
    providers: list[ProviderEvaluation]
    provider_comparison: ProviderComparison | None = None
    prediction_source_filter: PredictionSource | None = None
    prediction_source_counts: dict[PredictionSource, int] = Field(default_factory=dict)
    excluded_source_count: int = 0


def error_metrics(errors: list[float]) -> ErrorMetrics | None:
    if not errors:
        return None
    absolute = sorted(abs(error) for error in errors)
    return ErrorMetrics(
        count=len(errors),
        mae_s=mean(absolute),
        median_absolute_error_s=median(absolute),
        rmse_s=sqrt(mean(error * error for error in errors)),
        mean_signed_error_s=mean(errors),
        p90_absolute_error_s=absolute[ceil(0.9 * len(errors)) - 1],
    )


def paired_gain(errors: list[float], corrected: list[float], samples: int) -> PairedGain | None:
    if samples == 0 or len(errors) < MIN_BOOTSTRAP_HOLDOUT:
        return None
    gains = [abs(a) - abs(b) for a, b in zip(errors, corrected, strict=True)]
    count = len(gains)
    rng = Random(0)
    estimates = sorted(
        sum(gains[rng.randrange(count)] for _ in range(count)) / count
        for _ in range(samples)
    )
    return PairedGain(
        count=count, samples=samples, mean_s=mean(gains),
        lower_s=estimates[ceil(0.025 * samples) - 1],
        upper_s=estimates[ceil(0.975 * samples) - 1],
    )


def match_observations(
    left_rows: list[Observation], right_rows: list[Observation],
) -> tuple[list[tuple[Observation, Observation]], int, int, int]:
    left = {row.trip_id: row for row in left_rows}
    right = {row.trip_id: row for row in right_rows}
    pairs = []
    inconsistent = 0
    for trip_id in sorted(left.keys() & right.keys()):
        a, b = left[trip_id], right[trip_id]
        if (a.predicted_at, a.completed_at, a.actual_s) != (b.predicted_at, b.completed_at, b.actual_s):
            inconsistent += 1
            continue
        pairs.append((a, b))
    return pairs, len(left.keys() - right.keys()), len(right.keys() - left.keys()), inconsistent


def assess_reliability(
    left_rows: list[Observation], right_rows: list[Observation], cutoff: datetime,
    days: int | None, min_train: int, samples: int,
) -> ProviderReliability:
    if days is not None:
        left_rows = [row for row in left_rows if cutoff - row.completed_at <= timedelta(days=days)]
        right_rows = [row for row in right_rows if cutoff - row.completed_at <= timedelta(days=days)]
    pairs, left_only, right_only, inconsistent = match_observations(left_rows, right_rows)
    left_errors = [a.actual_s - a.predicted_s for a, _ in pairs]
    right_errors = [b.actual_s - b.predicted_s for _, b in pairs]
    return ProviderReliability(
        window_days=days, matched_count=len(pairs), left_only_count=left_only,
        right_only_count=right_only, inconsistent_count=inconsistent,
        sufficient=len(pairs) >= max(20, min_train),
        left_training=error_metrics(left_errors), right_training=error_metrics(right_errors),
        paired_gain=paired_gain(left_errors, right_errors, samples),
    )


def compare_provider_holdouts(
    left: str, right: str, holdout: dict[str, list[Observation]], samples: int
) -> ProviderComparison:
    pairs, left_only, right_only, inconsistent = match_observations(
        holdout.get(left, []), holdout.get(right, [])
    )
    left_errors = []
    right_errors = []
    average_errors = []
    lowest_errors = []
    for a, b in pairs:
        left_errors.append(a.actual_s - a.predicted_s)
        right_errors.append(b.actual_s - b.predicted_s)
        average_errors.append(a.actual_s - (a.predicted_s + b.predicted_s) / 2)
        lowest_errors.append(a.actual_s - min(a.predicted_s, b.predicted_s))
    gain = (
        mean(abs(a) - abs(b) for a, b in zip(left_errors, right_errors, strict=True))
        if left_errors else None
    )
    return ProviderComparison(
        left_provider=left,
        right_provider=right,
        matched_count=len(left_errors),
        left_only_count=left_only,
        right_only_count=right_only,
        inconsistent_count=inconsistent,
        left_baseline=error_metrics(left_errors),
        right_baseline=error_metrics(right_errors),
        average_eta_baseline=error_metrics(average_errors),
        lowest_eta_baseline=error_metrics(lowest_errors),
        mae_gain_s=gain,
        paired_gain=paired_gain(left_errors, right_errors, samples),
    )


def evaluate_weighted_eta(
    evidence: ProviderReliability, left: list[Observation], right: list[Observation],
    samples: int,
) -> WeightedEvaluation:
    if not evidence.sufficient or evidence.left_training is None or evidence.right_training is None:
        return WeightedEvaluation()
    # A 30-second regularizer and bounded weights are provisional research settings.
    a = evidence.left_training.mae_s + 30
    b = evidence.right_training.mae_s + 30
    left_weight = min(0.8, max(0.2, b / (a + b)))
    right_weight = 1 - left_weight
    pairs, _, _, _ = match_observations(left, right)
    average = [a.actual_s - (a.predicted_s + b.predicted_s) / 2 for a, b in pairs]
    weighted = [
        a.actual_s - (left_weight * a.predicted_s + right_weight * b.predicted_s)
        for a, b in pairs
    ]
    return WeightedEvaluation(
        left_weight=left_weight, right_weight=right_weight,
        metrics=error_metrics(weighted),
        mae_gain_vs_average_s=mean(
            abs(a) - abs(b) for a, b in zip(average, weighted, strict=True)
        ) if weighted else None,
        paired_gain_vs_average=paired_gain(average, weighted, samples),
    )


def evaluate_intervals(
    train: list[Observation], test: list[Observation], cutoff: datetime,
    days: int, min_train: int,
) -> IntervalEvaluation:
    split = cutoff - timedelta(days=days)
    fit = [row for row in train if row.completed_at <= split]
    calibration = [row for row in train if row.predicted_at >= split]
    report = IntervalEvaluation(
        fit_count=len(fit), calibration_count=len(calibration),
        crossing_count=len(train) - len(fit) - len(calibration),
        holdout_count=len(test),
    )
    if len(fit) < min_train or len(calibration) < max(20, min_train):
        return report
    bias = median(row.actual_s - row.predicted_s for row in fit)
    residuals = sorted(
        abs(row.actual_s - max(1.0, row.predicted_s + bias)) for row in calibration
    )
    radius = residuals[ceil(0.9 * (len(residuals) + 1)) - 1]
    report.bias_s = bias
    report.radius_s = radius
    centers = [max(1.0, row.predicted_s + bias) for row in test]
    if centers:
        bounds = [(max(0.0, center - radius), center + radius) for center in centers]
        report.coverage = mean(
            lo <= row.actual_s <= hi for row, (lo, hi) in zip(test, bounds, strict=True)
        )
        report.mean_width_s = mean(hi - lo for lo, hi in bounds)
        report.center_metrics = error_metrics([
            row.actual_s - center for row, center in zip(test, centers, strict=True)
        ])
    return report


def evaluate(
    observations: list[Observation], cutoff: datetime, min_train: int = 20, *,
    bootstrap_samples: int = 0, compare_providers: tuple[str, str] | None = None,
    recent_days: int | None = None,
    interval_calibration_days: int | None = None,
    weighted_eta: bool = False,
    prediction_source: PredictionSource | None = None,
) -> EvaluationReport:
    if weighted_eta and compare_providers is None:
        raise ValueError("Weighted ETA requires an explicit provider pair")
    if len(observations) > MAX_OBSERVATIONS:
        raise ValueError("Too many observations")
    if type(bootstrap_samples) is not int or (bootstrap_samples != 0 and not 200 <= bootstrap_samples <= 2000):
        raise ValueError("Bootstrap samples must be zero or between 200 and 2000")
    if recent_days is not None and (type(recent_days) is not int or not 1 <= recent_days <= 365):
        raise ValueError("Recent training window must be between 1 and 365 days")
    if interval_calibration_days is not None and (
        type(interval_calibration_days) is not int or not 1 <= interval_calibration_days <= 365
    ):
        raise ValueError("Calibration window must be between 1 and 365 days")
    if cutoff.utcoffset() is None:
        raise ValueError("Cutoff must be timezone-aware")
    if prediction_source not in (None, 'unverified', 'client_reported', 'server_issued'):
        raise ValueError("Unknown prediction source")
    if type(min_train) is not int or min_train < 1:
        raise ValueError("Minimum training count must be positive")

    training = defaultdict(list)
    holdout = defaultdict(list)
    seen = set()
    trip_splits = {}
    providers = set()
    excluded = 0
    excluded_source = 0
    source_counts: dict[PredictionSource, int] = defaultdict(int)

    for row in observations:
        key = (row.trip_id, row.provider)
        if key in seen:
            raise ValueError("Duplicate trip/provider observation")
        seen.add(key)
        source_counts[row.prediction_source] += 1
        if row.completed_at <= cutoff:
            split = "train"
        elif row.predicted_at >= cutoff:
            split = "holdout"
        else:
            split = "crossing"
        if trip_splits.setdefault(row.trip_id, split) != split:
            raise ValueError("Trip observations span different temporal splits")
        if prediction_source is not None and row.prediction_source != prediction_source:
            excluded_source += 1
            continue
        providers.add(row.provider)
        if split == "train":
            training[row.provider].append(row)
        elif split == "holdout":
            holdout[row.provider].append(row)
        else:
            excluded += 1

    comparison = None
    if compare_providers is not None:
        left, right = compare_providers
        if left == right or left not in providers or right not in providers:
            raise ValueError("Compare two distinct observed providers")
        comparison = compare_provider_holdouts(left, right, holdout, bootstrap_samples)
        comparison.reliability = assess_reliability(
            training[left], training[right], cutoff, recent_days, min_train, bootstrap_samples
        )
        if weighted_eta:
            comparison.weighted = evaluate_weighted_eta(
                comparison.reliability, holdout[left], holdout[right], bootstrap_samples
            )

    results = []
    for provider in sorted(providers):
        train = training[provider]
        test = holdout[provider]
        bias = None
        corrected = None
        gain = None
        corrected_errors: list[float] = []
        baseline_errors = [row.actual_s - row.predicted_s for row in test]
        if len(train) >= min_train:
            bias = median(row.actual_s - row.predicted_s for row in train)
            corrected_errors = [row.actual_s - max(1.0, row.predicted_s + bias) for row in test]
            corrected = error_metrics(corrected_errors)
            gain = paired_gain(baseline_errors, corrected_errors, bootstrap_samples)
        recent = None
        if recent_days is not None:
            recent_train = [
                row for row in train if cutoff - row.completed_at <= timedelta(days=recent_days)
            ]
            recent_bias = None
            recent_metrics = None
            recent_gain = None
            recent_interval = None
            if len(recent_train) >= min_train:
                recent_bias = median(row.actual_s - row.predicted_s for row in recent_train)
                recent_errors = [row.actual_s - max(1.0, row.predicted_s + recent_bias) for row in test]
                recent_metrics = error_metrics(recent_errors)
                if recent_metrics is not None and corrected is not None:
                    recent_gain = corrected.mae_s - recent_metrics.mae_s
                    recent_interval = paired_gain(corrected_errors, recent_errors, bootstrap_samples)
            recent = RecentEvaluation(
                window_days=recent_days,
                training_count=len(recent_train),
                bias_s=recent_bias,
                corrected=recent_metrics,
                mae_gain_vs_global_s=recent_gain,
                paired_gain_vs_global=recent_interval,
            )
        results.append(
            ProviderEvaluation(
                provider=provider,
                training_count=len(train),
                holdout_count=len(test),
                bias_s=bias,
                baseline=error_metrics(baseline_errors),
                corrected=corrected,
                paired_gain=gain,
                recent=recent,
                interval=evaluate_intervals(
                    train, test, cutoff, interval_calibration_days, min_train
                ) if interval_calibration_days is not None else None,
            )
        )
    return EvaluationReport(
        cutoff=cutoff,
        min_train=min_train,
        excluded_crossing_count=excluded,
        providers=results,
        provider_comparison=comparison,
        prediction_source_filter=prediction_source,
        prediction_source_counts=dict(source_counts),
        excluded_source_count=excluded_source,
    )
