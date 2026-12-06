from datetime import datetime
from decimal import Decimal
from typing import Literal

from pydantic import AwareDatetime, BaseModel, ConfigDict, Field

Source = Literal["balad", "neshan"]


class RoundedEstimate(BaseModel):
    distance_reported_m: int
    distance_rounding_m: Literal[100] = 100
    duration_lower_s: int
    duration_upper_exclusive_s: int


class SummaryImport(BaseModel):
    source: Source
    received_at: AwareDatetime
    estimates: list[RoundedEstimate]


class SummaryRow(BaseModel):
    model_config = ConfigDict(allow_inf_nan=False)
    km: float = Field(gt=0, le=50_000, strict=True)
    minutes: int = Field(gt=0, le=10_080, strict=True)


def import_summary(source: Source, payload: dict, received_at: datetime) -> SummaryImport:
    """Import rounded car estimates without asserting route geometry or freshness."""
    if source not in ("balad", "neshan") or not isinstance(payload, dict):
        raise ValueError("Unsupported summary source or payload")
    if source == "neshan" and payload.get("mode") != "car":
        raise ValueError("Only car estimates are supported")
    rows = payload.get("routes")
    if not isinstance(rows, list) or not 1 <= len(rows) <= 3:
        raise ValueError("Expected one to three route summaries")
    estimates = []
    for raw in rows:
        if not isinstance(raw, dict):
            raise TypeError("Invalid route summary")
        row = SummaryRow(
            km=raw.get("km" if source == "balad" else "distance_km"),
            minutes=raw.get("minutes" if source == "balad" else "duration_min"),
        )
        distance_m = Decimal(str(row.km)) * 1000
        if distance_m % 100 != 0:
            raise ValueError("Unexpected distance precision")
        # Balad truncates minutes; Neshan rounds to the nearest minute.
        lower = row.minutes * 60 - (30 if source == "neshan" else 0)
        estimates.append(RoundedEstimate(
            distance_reported_m=int(distance_m),
            duration_lower_s=lower,
            duration_upper_exclusive_s=lower + 60,
        ))
    return SummaryImport(source=source, received_at=received_at, estimates=estimates)
