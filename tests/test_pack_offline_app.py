import hashlib
import json

import pytest

from scripts.pack_offline_app import pack


def test_pack_removes_network_graph_paths_and_hashes_assets(tmp_path):
    work = tmp_path / "input"
    tiles = work / "tiles" / "0"
    tiles.mkdir(parents=True)
    (tiles / "001.gph").write_bytes(b"fixture")
    (work / "valhalla.json").write_text(json.dumps({
        "mjolnir": {"tile_dir": "/local", "tile_url": "https://example.test/tiles",
                    "traffic_extract": "/tmp/traffic", "admin": "/tmp/admin"}
    }))
    (work / "roads.geojson").write_text("{}")
    (work / "places.json").write_text(json.dumps([{
        "name": "Fixture", "aliases": [], "kind": "point",
        "point": {"lat": 36.84, "lon": 54.43},
    }]))
    destination = tmp_path / "assets"
    manifest = pack(work, destination)
    assert manifest["region"] == "gorgan-261205"
    assert manifest["files"]["tiles/0/001.gph"]["sha256"] == hashlib.sha256(b"fixture").hexdigest()
    config = json.loads((destination / "gorgan" / "config.json").read_text())
    assert config["mjolnir"] == {"tile_dir": "tiles"}
    snapshot = json.loads((destination / "gorgan" / "places.json").read_text())
    assert snapshot["source"] == "openstreetmap"
    assert snapshot["places"][0]["name"] == "Fixture"
    assert (destination / "gorgan" / "NOTICE.txt").is_file()
    region = json.loads((destination / "regions.json").read_text(encoding="utf-8"))["regions"][0]
    assert region["id"] == manifest["region"]
    assert region["assetBytes"] == sum(entry["bytes"] for entry in manifest["files"].values())
    with pytest.raises(ValueError):
        pack(work, destination)


def test_pack_rejects_unexpected_graph_file(tmp_path):
    work = tmp_path / "input"
    tiles = work / "tiles"
    tiles.mkdir(parents=True)
    (tiles / "unexpected.json").write_text("{}")
    with pytest.raises(ValueError):
        pack(work, tmp_path / "assets")
    assert not (tmp_path / "assets").exists()

def test_export_archive_contains_only_trusted_files(tmp_path):
    from zipfile import ZipFile

    from scripts.pack_offline_app import export_archive

    root = tmp_path / "assets"
    region = root / "gorgan"
    region.mkdir(parents=True)
    (region / "config.json").write_bytes(b"fixture")
    (region / "manifest.json").write_text(json.dumps({
        "files": {"config.json": {"bytes": 7, "sha256": hashlib.sha256(b"fixture").hexdigest()}}
    }))
    target = tmp_path / "pack.zip"
    export_archive(region, target)
    with ZipFile(target) as archive:
        assert archive.namelist() == ["config.json"]
        assert archive.read("config.json") == b"fixture"
    (region / "config.json").write_bytes(b"altered")
    with pytest.raises(ValueError):
        export_archive(region, tmp_path / "bad.zip")
    assert not (tmp_path / "bad.zip").exists()

def test_combines_two_real_region_descriptors(tmp_path):
    from scripts.pack_offline_app import combine_catalogs

    work = tmp_path / "input"
    tiles = work / "tiles" / "0"
    tiles.mkdir(parents=True)
    (tiles / "001.gph").write_bytes(b"fixture")
    (work / "valhalla.json").write_text(json.dumps({"mjolnir": {"tile_dir": "/local"}}))
    (work / "roads.geojson").write_text("{}")
    (work / "places.json").write_text(json.dumps([{
        "name": "Fixture", "aliases": [], "kind": "point",
        "point": {"lat": 36.84, "lon": 54.43},
    }]))
    first, second = tmp_path / "one", tmp_path / "two"
    pack(work, first)
    pack(work, second, key="aliabad")
    combine_catalogs(first, second)
    catalog = json.loads((first / "regions.json").read_text(encoding="utf-8"))
    assert [row["id"] for row in catalog["regions"]] == ["gorgan-261205", "aliabad-261205"]
    assert (first / "aliabad" / "tiles" / "0" / "001.gph").is_file()
    with pytest.raises(ValueError):
        combine_catalogs(first, second)
