from collections import defaultdict
from datetime import datetime
from math import ceil, sqrt
from statistics import mean, median
from typing import Annotated

from pydantic import AwareDatetime, BaseModel, ConfigDict, Field, model_validator

Duration = Annotated[float, Field(gt=0, le=604800, strict=True)]


class Observation(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True, allow_inf_nan=False)
    trip_id: str = Field(min_length=1, max_length=128)
    provider: str = Field(min_length=1, max_length=64)
    predicted_at: AwareDatetime
    completed_at: AwareDatetime
    predicted_s: Duration
    actual_s: Duration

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


class ProviderEvaluation(BaseModel):
    provider: str
    training_count: int
    holdout_count: int
    bias_s: float | None
    baseline: ErrorMetrics | None
    corrected: ErrorMetrics | None


class EvaluationReport(BaseModel):
    cutoff: AwareDatetime
    min_train: int
    excluded_crossing_count: int
    providers: list[ProviderEvaluation]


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


def evaluate(
    observations: list[Observation], cutoff: datetime, min_train: int = 20
) -> EvaluationReport:
    if cutoff.utcoffset() is None:
        raise ValueError("Cutoff must be timezone-aware")
    if min_train < 1:
        raise ValueError("Minimum training count must be positive")

    training = defaultdict(list)
    holdout = defaultdict(list)
    seen = set()
    trip_splits = {}
    providers = set()
    excluded = 0

    for row in observations:
        key = (row.trip_id, row.provider)
        if key in seen:
            raise ValueError("Duplicate trip/provider observation")
        seen.add(key)
        providers.add(row.provider)
        if row.completed_at <= cutoff:
            split = "train"
            training[row.provider].append(row)
        elif row.predicted_at >= cutoff:
            split = "holdout"
            holdout[row.provider].append(row)
        else:
            split = "crossing"
            excluded += 1
        if trip_splits.setdefault(row.trip_id, split) != split:
            raise ValueError("Trip observations span different temporal splits")

    results = []
    for provider in sorted(providers):
        train = training[provider]
        test = holdout[provider]
        bias = None
        corrected = None
        if len(train) >= min_train:
            bias = median(row.actual_s - row.predicted_s for row in train)
            corrected = error_metrics([
                row.actual_s - max(1.0, row.predicted_s + bias) for row in test
            ])
        results.append(
            ProviderEvaluation(
                provider=provider,
                training_count=len(train),
                holdout_count=len(test),
                bias_s=bias,
                baseline=error_metrics([row.actual_s - row.predicted_s for row in test]),
                corrected=corrected,
            )
        )
    return EvaluationReport(
        cutoff=cutoff,
        min_train=min_train,
        excluded_crossing_count=excluded,
        providers=results,
    )
