import pytest

from scripts.check_map_matching import synthetic_request


def test_synthetic_replay_is_deterministic_and_preserves_input():
    shape = [[54.43, 36.84 + i * 0.0001] for i in range(50)]
    original = [point.copy() for point in shape]
    first = synthetic_request(shape, target_samples=20)
    assert first == synthetic_request(shape, target_samples=20)
    assert shape == original
    assert 3 <= len(first.samples) <= 64
    assert first.consent
    assert all(1 <= b.elapsed_ms - a.elapsed_ms <= 15_000
               for a, b in zip(first.samples, first.samples[1:]))


def test_synthetic_replay_rejects_implausible_geometry_without_relaxing_validation():
    with pytest.raises(ValueError):
        synthetic_request([[54.43, 36.84], [54.43, 37.84], [54.43, 38.84]])
    with pytest.raises(ValueError):
        synthetic_request([[54.43, 36.84]], target_samples=0)
