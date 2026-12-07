import hashlib

import pytest

from scripts.offline_reference import graph_identity


def test_graph_digest_is_deterministic_and_sensitive_to_files(tmp_path):
    tile_b = tmp_path / "2" / "002.gph"
    tile_a = tmp_path / "1" / "001.gph"
    for tile, body in [(tile_b, b"two"), (tile_a, b"one")]:
        tile.parent.mkdir()
        tile.write_bytes(body)
    one = hashlib.sha256(b"one").hexdigest()
    two = hashlib.sha256(b"two").hexdigest()
    expected = hashlib.sha256(f"1/001.gph\n{one}\n2/002.gph\n{two}\n".encode()).hexdigest()
    assert graph_identity(tmp_path) == {"tileCount": 2, "tileBytes": 6, "sha256": expected}
    tile_a.write_bytes(b"ten")
    assert graph_identity(tmp_path)["sha256"] != expected


def test_graph_digest_rejects_empty_or_unexpected_tiles(tmp_path):
    with pytest.raises(ValueError, match="empty"):
        graph_identity(tmp_path)
    (tmp_path / "metadata.json").write_text("{}")
    with pytest.raises(ValueError, match="Unexpected"):
        graph_identity(tmp_path)