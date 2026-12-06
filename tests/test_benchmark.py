from scripts.benchmark import percentiles


def test_percentiles_use_nearest_rank():
    assert percentiles([9, 1, 2, 3]) == {
        "p50_ms": 2,
        "p95_ms": 9,
        "p99_ms": 9,
    }


def test_empty_percentiles_are_not_fabricated():
    assert percentiles([]) is None
