from __future__ import annotations

import math
from bisect import bisect_right
from itertools import combinations
from typing import TYPE_CHECKING, Literal

from pydantic import BaseModel, Field

if TYPE_CHECKING:
    from rahvane.routing import Coordinate, Route

EARTH_RADIUS_M = 6_371_008.8
TARGET_SPACING_M = 50
MAX_SAMPLES = 128
MAX_CANDIDATES = 6
MAX_TOTAL_VERTICES = 20_000

Vector = tuple[float, float, float]


class RoutePair(BaseModel):
    left_index: int
    right_index: int
    frechet_distance_m: float
    left_sample_count: int
    right_sample_count: int
    left_sample_spacing_m: float
    right_sample_spacing_m: float
    eta_delta_s: float
    distance_delta_m: float


class Comparison(BaseModel):
    method: Literal["sampled_discrete_frechet"] = "sampled_discrete_frechet"
    status: Literal["ok", "insufficient_routes", "candidate_limit", "geometry_limit", "invalid_geometry"]
    pairs: list[RoutePair] = Field(default_factory=list)


def unit_vector(point: Coordinate) -> Vector:
    lon, lat = map(math.radians, point)
    return math.cos(lat) * math.cos(lon), math.cos(lat) * math.sin(lon), math.sin(lat)


def chord_to_m(chord: float) -> float:
    return 2 * EARTH_RADIUS_M * math.asin(min(1.0, chord / 2))


def sample_geometry(geometry: list[Coordinate]) -> tuple[list[Vector], float]:
    points = [geometry[0]]
    vectors = [unit_vector(geometry[0])]
    offsets = [0.0]
    for point in geometry[1:]:
        vector = unit_vector(point)
        length = chord_to_m(math.dist(vectors[-1], vector))
        if length < 1e-6:
            continue
        points.append(point)
        vectors.append(vector)
        offsets.append(offsets[-1] + length)
    total = offsets[-1]
    if total == 0:
        raise ValueError("Geometry has no length")

    count = min(MAX_SAMPLES, max(2, math.ceil(total / TARGET_SPACING_M) + 1))
    spacing = total / (count - 1)
    samples = [vectors[0]]
    for i in range(1, count - 1):
        offset = i * spacing
        segment = min(bisect_right(offsets, offset) - 1, len(points) - 2)
        fraction = (offset - offsets[segment]) / (offsets[segment + 1] - offsets[segment])
        lon, lat = points[segment]
        next_lon, next_lat = points[segment + 1]
        # Use the short longitude interval when crossing the antimeridian.
        lon_delta = (next_lon - lon + 180) % 360 - 180
        samples.append(unit_vector((lon + fraction * lon_delta, lat + fraction * (next_lat - lat))))
    samples.append(vectors[-1])
    return samples, spacing


def discrete_frechet_m(left: list[Vector], right: list[Vector]) -> float:
    previous = [math.inf] * (len(right) + 1)
    previous[0] = 0.0
    for a in left:
        current = [math.inf] * (len(right) + 1)
        for j, b in enumerate(right, 1):
            current[j] = max(math.dist(a, b), min(previous[j], previous[j - 1], current[j - 1]))
        previous = current
    return chord_to_m(previous[-1])


def compare_routes(routes: list[Route]) -> Comparison:
    if len(routes) < 2:
        return Comparison(status="insufficient_routes")
    if len(routes) > MAX_CANDIDATES:
        return Comparison(status="candidate_limit")
    if sum(len(route.geometry) for route in routes) > MAX_TOTAL_VERTICES:
        return Comparison(status="geometry_limit")
    try:
        samples = [sample_geometry(route.geometry) for route in routes]
    except ValueError:
        return Comparison(status="invalid_geometry")

    pairs = []
    for i, j in combinations(range(len(routes)), 2):
        left, left_spacing = samples[i]
        right, right_spacing = samples[j]
        pairs.append(
            RoutePair(
                left_index=i,
                right_index=j,
                frechet_distance_m=discrete_frechet_m(left, right),
                left_sample_count=len(left),
                right_sample_count=len(right),
                left_sample_spacing_m=left_spacing,
                right_sample_spacing_m=right_spacing,
                eta_delta_s=routes[j].duration_s - routes[i].duration_s,
                distance_delta_m=routes[j].distance_m - routes[i].distance_m,
            )
        )
    return Comparison(status="ok", pairs=pairs)
