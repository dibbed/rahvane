import pytest

from rahvane import edge_overlap as overlap


def edge(edge_id, length=100, start=0, end=1):
    return overlap.EdgeSpan(edge_id=edge_id, length_m=length, start=start, end=end)


def route(*spans, graph="fixture-v1"):
    return overlap.MatchedRoute(graph_id=graph, edges=list(spans))


def test_partial_edge_overlap():
    result = overlap.compare_edges(
        route(edge(1, start=0.1, end=0.6), edge(2, 200)),
        route(edge(1, start=0.4, end=0.9), edge(3, 100)),
    )
    assert result.shared_m == pytest.approx(20)
    assert result.left_m == pytest.approx(250)
    assert result.right_m == pytest.approx(150)
    assert result.jaccard == pytest.approx(20 / 380)


def test_repeated_traversal_is_union_not_double_counted():
    result = overlap.compare_edges(
        route(edge(1, start=0, end=0.6), edge(1, start=0.4, end=1)),
        route(edge(1)),
    )
    assert result.shared_m == 100
    assert result.left_m == 100
    assert result.jaccard == 1


def test_opposite_direction_ids_and_parallel_edges_do_not_match():
    result = overlap.compare_edges(route(edge(1), edge(2)), route(edge(3), edge(4)))
    assert result.shared_m == 0
    assert result.jaccard == 0


def test_graph_versions_cannot_be_compared():
    with pytest.raises(ValueError, match="graph"):
        overlap.compare_edges(route(edge(1)), route(edge(1), graph="fixture-v2"))


def test_inconsistent_edge_length_is_rejected():
    with pytest.raises(ValueError, match="length"):
        overlap.compare_edges(route(edge(1)), route(edge(1, 200)))


@pytest.mark.parametrize("start,end", [(0.8, 0.2), (0.5, 0.5), (-0.1, 1), (0, 1.1)])
def test_invalid_edge_spans(start, end):
    with pytest.raises(ValueError):
        edge(1, start=start, end=end)


def test_disjoint_spans_on_same_edge():
    result = overlap.compare_edges(
        route(edge(1, start=0, end=0.2)),
        route(edge(1, start=0.8, end=1)),
    )
    assert result.shared_m == 0
    assert result.jaccard == 0


def test_subnormal_lengths_and_spans_are_rejected():
    with pytest.raises(ValueError):
        edge(1, length=1e-300)
    with pytest.raises(ValueError):
        edge(1, end=1e-300)
