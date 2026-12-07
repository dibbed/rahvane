from datetime import datetime, timedelta
from typing import Literal

from pydantic import AwareDatetime, BaseModel, ConfigDict, Field, model_validator

from rahvane.edge_overlap import MatchedRoute

MAX_OBSERVATION_AGE = timedelta(minutes=15)


class EdgeObservation(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True, allow_inf_nan=False)
    edge_id: int = Field(ge=0, le=2**64 - 1, strict=True)
    length_m: float = Field(ge=0.001, le=1_000_000, strict=True)
    state: Literal["speed_observation", "reported_closure"]
    speed_mps: float | None = Field(default=None, ge=0.1, le=55, strict=True)
    observed_at: AwareDatetime
    valid_until: AwareDatetime

    @model_validator(mode="after")
    def check_observation(self):
        if self.valid_until <= self.observed_at:
            raise ValueError("Observation expiry must follow its timestamp")
        if (self.state == "speed_observation") != (self.speed_mps is not None):
            raise ValueError("Only a speed observation may include speed")
        return self


class TrafficSnapshot(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True)
    graph_id: str = Field(min_length=1, max_length=128)
    source: str = Field(min_length=1, max_length=128)
    observations: tuple[EdgeObservation, ...] = Field(max_length=20_000)

    @model_validator(mode="after")
    def unique_edges(self):
        if len({item.edge_id for item in self.observations}) != len(self.observations):
            raise ValueError("Duplicate directed edge observation")
        return self


class TrafficAssessment(BaseModel):
    status: Literal["unknown", "partial_estimate", "complete_estimate", "reported_closure"]
    route_m: float
    covered_m: float
    stale_m: float
    unmatched_m: float
    closure_m: float
    covered_duration_s: float | None
    complete_eta_s: float | None


def assess_traffic(
    route: MatchedRoute, snapshot: TrafficSnapshot, *, now: datetime,
) -> TrafficAssessment:
    if now.utcoffset() is None:
        raise ValueError("Assessment time must be timezone aware")
    observations = (
        {item.edge_id: item for item in snapshot.observations}
        if route.graph_id == snapshot.graph_id else {}
    )
    covered = stale = unmatched = closed = duration = 0.0
    for edge in route.edges:
        length = edge.length_m * (edge.end - edge.start)
        item = observations.get(edge.edge_id)
        if item is None or item.length_m != edge.length_m:
            unmatched += length
        elif not item.observed_at <= now < item.valid_until or now - item.observed_at > MAX_OBSERVATION_AGE:
            stale += length
        elif item.state == "reported_closure":
            closed += length
        elif item.speed_mps is not None:
            # Partial spans assume uniform speed on that measured directed edge.
            covered += length
            duration += length / item.speed_mps
    if closed:
        status = "reported_closure"
    elif covered and not (stale or unmatched):
        status = "complete_estimate"
    elif covered:
        status = "partial_estimate"
    else:
        status = "unknown"
    return TrafficAssessment(
        status=status, route_m=covered + stale + unmatched + closed,
        covered_m=covered, stale_m=stale, unmatched_m=unmatched, closure_m=closed,
        covered_duration_s=duration if covered else None,
        complete_eta_s=duration if status == "complete_estimate" else None,
    )
