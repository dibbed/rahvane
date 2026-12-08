from __future__ import annotations

import math
from collections import defaultdict
from datetime import timedelta
from typing import TYPE_CHECKING, Literal

from pydantic import BaseModel

if TYPE_CHECKING:
    from rahvane.evaluation import EvaluationReport
    from rahvane.routing import Coordinate, Route


class RouteScore(BaseModel):
    route_index: int
    reported_eta_s: float
    distance_penalty_s: float
    cost_s: float


class RouteSelection(BaseModel):
    route_index: int
    runner_up_index: int | None
    cost_margin_s: float | None
    reason: Literal[
        "only_candidate", "input_order_tiebreak", "distance_preference_tradeoff", "lowest_cost"
    ]


class Ranking(BaseModel):
    policy: Literal["reported_eta_plus_distance_penalty"] = "reported_eta_plus_distance_penalty"
    scores: list[RouteScore]
    identical_geometry_groups: list[list[int]]
    selection: RouteSelection | None = None


def rank_routes(routes: list[Route], distance_penalty_s_per_km: float) -> Ranking:
    if not math.isfinite(distance_penalty_s_per_km) or distance_penalty_s_per_km < 0:
        raise ValueError("Distance penalty must be finite and non-negative")
    scores = []
    geometry_indices: dict[tuple[Coordinate, ...], list[int]] = defaultdict(list)
    for index, route in enumerate(routes):
        penalty = route.distance_m / 1000 * distance_penalty_s_per_km
        scores.append(
            RouteScore(
                route_index=index,
                reported_eta_s=route.duration_s,
                distance_penalty_s=penalty,
                cost_s=route.duration_s + penalty,
            )
        )
        geometry_indices[tuple(route.geometry)].append(index)
    scores.sort(key=lambda score: (score.cost_s, score.route_index))
    selection = None
    if scores:
        winner = scores[0]
        runner_up = scores[1] if len(scores) > 1 else None
        if runner_up is None:
            reason = "only_candidate"
        elif winner.cost_s == runner_up.cost_s:
            reason = "input_order_tiebreak"
        elif any(score.reported_eta_s < winner.reported_eta_s for score in scores):
            reason = "distance_preference_tradeoff"
        else:
            reason = "lowest_cost"
        selection = RouteSelection(
            route_index=winner.route_index,
            runner_up_index=runner_up.route_index if runner_up else None,
            cost_margin_s=runner_up.cost_s - winner.cost_s if runner_up else None,
            reason=reason,
        )
    return Ranking(
        selection=selection,
        scores=scores,
        identical_geometry_groups=[
            indices for indices in geometry_indices.values() if len(indices) > 1
        ],
    )


class ShadowScore(RouteScore):
    calibrated_eta_s: float | None = None
    uncertainty_penalty_s: float | None = None


class ShadowRanking(BaseModel):
    mode: Literal["baseline", "calibrated"]
    reason: Literal["missing_or_stale_evidence", "all_candidates_calibrated"]
    scores: list[ShadowScore]


def rank_shadow_routes(
    routes: list[Route], report: EvaluationReport, distance_penalty_s_per_km: float,
    *, uncertainty_weight: float = 0.0,
) -> ShadowRanking:
    """Offline experiment. Never used by the live router."""
    if not math.isfinite(uncertainty_weight) or not 0 <= uncertainty_weight <= 1:
        raise ValueError("Uncertainty weight must be between zero and one")
    baseline = rank_routes(routes, distance_penalty_s_per_km)
    profiles = {row.provider: row.interval for row in report.providers}
    minimum = max(20, report.min_train)
    usable = bool(routes) and len(profiles) == len(report.providers)
    scores = []
    for score in baseline.scores:
        route = routes[score.route_index]
        interval = profiles.get(route.provider)
        if (
            route.received_at.utcoffset() is None
            or not timedelta(0) <= route.received_at - report.cutoff <= timedelta(days=30)
            or interval is None
            or interval.fit_count < minimum or interval.calibration_count < minimum
            or interval.bias_s is None or interval.radius_s is None
            or not math.isfinite(interval.bias_s) or not math.isfinite(interval.radius_s)
            or interval.radius_s < 0
            or abs(interval.bias_s) > 604800 or interval.radius_s > 1209600
        ):
            usable = False
            break
        eta = max(1.0, route.duration_s + interval.bias_s)
        uncertainty = interval.radius_s * uncertainty_weight
        scores.append(ShadowScore(
            route_index=score.route_index, reported_eta_s=score.reported_eta_s,
            distance_penalty_s=score.distance_penalty_s,
            calibrated_eta_s=eta, uncertainty_penalty_s=uncertainty,
            cost_s=eta + score.distance_penalty_s + uncertainty,
        ))
    if not usable:
        return ShadowRanking(
            mode="baseline", reason="missing_or_stale_evidence",
            scores=[ShadowScore(**score.model_dump()) for score in baseline.scores],
        )
    scores.sort(key=lambda score: (score.cost_s, score.route_index))
    return ShadowRanking(mode="calibrated", reason="all_candidates_calibrated", scores=scores)
