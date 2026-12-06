import pytest

from rahvane import trace_overlap


def edge(edge_id, begin, end, length=0.1, **fractions):
    return {"id": edge_id, "begin_shape_index": begin, "end_shape_index": end,
            "length": length, **fractions}


def trace(*edges):
    return {"units": "kilometers", "edges": list(edges), "alternate_paths": []}


def test_only_full_edges_are_compared():
    left = trace(edge(1, 0, 1, 0.007, source_percent_along=0.814),
                 edge(2, 1, 2), edge(3, 2, 3, 0.2))
    right = trace(edge(1, 0, 1, 0.007, source_percent_along=0.814),
                  edge(2, 1, 2), edge(4, 2, 3, 0.3))
    result = trace_overlap.compare_traces(left, right, "test-graph")
    assert result.left.excluded_partial_edges == 1
    assert result.right.excluded_partial_edges == 1
    assert result.left.reported_partial_m == 7
    assert result.overlap.shared_m == 100
    assert result.overlap.left_m == 300
    assert result.overlap.right_m == 400
    assert result.overlap.jaccard == pytest.approx(1 / 6)


def test_partial_only_route_is_not_comparable():
    left = trace(edge(1, 0, 1, 0.04, source_percent_along=0.5))
    result = trace_overlap.compare_traces(left, trace(edge(2, 0, 1)), "test")
    assert result.overlap is None
    assert result.left.excluded_partial_edges == 1


@pytest.mark.parametrize("data", [
    {"units": "miles", "edges": [], "alternate_paths": []},
    trace(),
    trace(edge(1, 0, 1), edge(2, 2, 3)),
    trace(edge(1, 0, 1, -0.1)),
    trace(edge(1, 0, 1, source_percent_along=0.9, target_percent_along=0.1)),
    trace(edge(1, 1, 2)),
    trace(edge(1, 0, 1, 0.1005)),
])
def test_invalid_trace_is_rejected(data):
    with pytest.raises(ValueError):
        trace_overlap.compare_traces(data, trace(edge(2, 0, 1)), "test")


def test_resolve_partial_edges_from_canonical_lengths():
    left = trace(edge(1, 0, 1, 0.007, source_percent_along=0.814), edge(2, 1, 2))
    right = trace(edge(1, 0, 1, 0.004, source_percent_along=0.9), edge(3, 1, 2))
    result = trace_overlap.compare_traces(left, right, "test-graph", canonical_lengths={1: 42})
    assert result.scope == "resolved_spans"
    assert result.left.excluded_partial_edges == 0
    assert result.left.resolved_partial_edges == 1
    assert result.left.unique_full_edge_m == 100
    assert result.overlap.shared_m == pytest.approx(4.2)
    assert result.overlap.left_m == pytest.approx(107.812)


@pytest.mark.parametrize("lengths", [{}, {1: 100}, {1: 0}, {1: True}])
def test_unresolved_or_inconsistent_partial_edge_rejected(lengths):
    partial = trace(edge(1, 0, 1, 0.007, source_percent_along=0.814))
    with pytest.raises(ValueError):
        trace_overlap.compare_traces(partial, trace(edge(2, 0, 1)), "test",
                                     canonical_lengths=lengths)


def test_partial_and_full_canonical_lengths_must_agree():
    partial = trace(edge(1, 0, 1, 0.007, source_percent_along=0.814))
    with pytest.raises(ValueError, match="length"):
        trace_overlap.compare_traces(partial, trace(edge(1, 0, 1, 0.043)), "test",
                                     canonical_lengths={1: 42})
