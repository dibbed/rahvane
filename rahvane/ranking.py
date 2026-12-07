from __future__ import annotations

import math
from collections import defaultdict
from typing import TYPE_CHECKING, Literal

from pydantic import BaseModel

if TYPE_CHECKING:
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
