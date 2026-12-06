from datetime import UTC, datetime

import pytest

from rahvane import comparison
from rahvane.routing import Route


def route(geometry, eta=120, distance=1000):
    return Route(
        provider="test",
        geometry=geometry,
        duration_s=eta,
        distance_m=distance,
        received_at=datetime.now(UTC),
    )


def test_different_sampling_on_same_line():
    a = route([(54.43, 36.84), (54.44, 36.84)])
    b = route([(54.43, 36.84), (54.435, 36.84), (54.44, 36.84)], 135, 1050)
    result = comparison.compare_routes([a, b])
    pair = result.pairs[0]
    assert result.status == "ok"
    assert (pair.left_index, pair.right_index) == (0, 1)
    assert pair.frechet_distance_m < 1
    assert pair.eta_delta_s == 15
    assert pair.distance_delta_m == 50


def test_parallel_roads_are_not_declared_identical():
    a = route([(54.43, 36.84), (54.44, 36.84)])
    b = route([(54.43, 36.8402), (54.44, 36.8402)])
    pair = comparison.compare_routes([a, b]).pairs[0]
    assert pair.frechet_distance_m == pytest.approx(22.24, abs=1)
    assert pair.left_sample_spacing_m > 0


def test_reverse_direction_is_far_apart():
    shape = [(54.43, 36.84), (54.44, 36.84)]
    pair = comparison.compare_routes([route(shape), route(shape[::-1])]).pairs[0]
    assert pair.frechet_distance_m > 850


def test_long_routes_are_bounded_and_report_coarse_spacing():
    shape = [(0.0, 0.0), (10.0, 0.0)]
    pair = comparison.compare_routes([route(shape), route(shape)]).pairs[0]
    assert pair.left_sample_count == 128
    assert pair.left_sample_spacing_m > 1000
    assert pair.frechet_distance_m == 0


def test_antimeridian_does_not_cross_the_world():
    a = route([(179.99, 0), (-179.99, 0)])
    b = route([(179.99, 0), (180, 0), (-179.99, 0)])
    pair = comparison.compare_routes([a, b]).pairs[0]
    assert pair.frechet_distance_m < 1
    assert pair.left_sample_spacing_m < 60


def test_degenerate_geometry_is_not_compared():
    a = route([(54.43, 36.84), (54.43, 36.84)])
    b = route([(54.43, 36.84), (54.44, 36.84)])
    result = comparison.compare_routes([a, b])
    assert result.status == "invalid_geometry"
    assert not result.pairs


def test_candidate_limit_and_insufficient_routes():
    a = route([(54.43, 36.84), (54.44, 36.84)])
    assert comparison.compare_routes([a]).status == "insufficient_routes"
    result = comparison.compare_routes([a] * 7)
    assert result.status == "candidate_limit"
    assert not result.pairs


def test_total_vertex_budget_is_explicit():
    shape = [(54.43, 36.84), (54.44, 36.84)] * 5001
    result = comparison.compare_routes([route(shape), route(shape)])
    assert result.status == "geometry_limit"
    assert not result.pairs
