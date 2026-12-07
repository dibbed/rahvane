import argparse
import hashlib
import json
import re
import shutil
import tempfile
from pathlib import Path

from rahvane.places import PlaceIndex
from scripts.offline_reference import graph_identity

REGION = "gorgan-261205"
LIMITS = {"config.json": 256_000, "roads.geojson": 8_000_000, "places.json": 16_000_000}


def pack(work: Path, destination: Path) -> dict:
    if destination.exists():
        raise ValueError("Offline pack output already exists")
    graph = graph_identity(work / "tiles")
    if graph["tileBytes"] > 32_000_000 or graph["tileCount"] > 990:
        raise ValueError("Offline graph exceeds app limits")
    destination.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=destination.parent, prefix="pack-") as directory:
        stage = Path(directory) / "assets"
        region = stage / "gorgan"
        region.mkdir(parents=True)
        config = json.loads((work / "valhalla.json").read_text(encoding="utf-8"))
        mjolnir = config["mjolnir"]
        mjolnir["tile_dir"] = "tiles"
        for key in ("tile_extract", "tile_url", "admin", "timezone", "traffic_extract"):
            mjolnir.pop(key, None)
        (region / "config.json").write_text(json.dumps(config), encoding="utf-8")
        for name in ("roads.geojson", "places.json"):
            source = work / name
            if source.is_symlink() or not 1 <= source.stat().st_size <= LIMITS[name]:
                raise ValueError(f"Invalid offline asset: {name}")
            if name == "places.json":
                snapshot = PlaceIndex.load(str(source)).snapshot
                if snapshot is None:
                    raise ValueError("Offline place snapshot exceeds app limits")
                (region / name).write_bytes(snapshot)
            else:
                shutil.copyfile(source, region / name)
        shutil.copytree(work / "tiles", region / "tiles")
        files = {}
        for file in sorted(region.rglob("*")):
            if not file.is_file():
                continue
            relative = file.relative_to(region).as_posix()
            limit = LIMITS.get(relative, 8_000_000)
            if relative not in LIMITS and not re.fullmatch(r"tiles/[0-9]+(?:/[0-9]+)*\.gph", relative):
                raise ValueError("Unexpected offline asset")
            size = file.stat().st_size
            if not 1 <= size <= limit:
                raise ValueError("Offline asset exceeds limits")
            with file.open("rb") as stream:
                files[relative] = {"bytes": size, "sha256": hashlib.file_digest(stream, "sha256").hexdigest()}
        manifest = {"region": REGION, "graph": graph, "files": files}
        (region / "manifest.json").write_text(json.dumps(manifest, indent=2), encoding="utf-8")
        (region / "NOTICE.txt").write_text(
            "Map data (c) OpenStreetMap contributors, ODbL 1.0.\n"
            "https://www.openstreetmap.org/copyright\n"
            "https://opendatacommons.org/licenses/odbl/1-0/\n"
            "Pinned sources and build instructions: https://github.com/dibbed/rahvane\n"
            "Gorgan fixture from Geofabrik Iran, 2026-12-05; not a current road map.\n"
            "Routing engine: Valhalla; mobile wrapper: Rallista valhalla-mobile 0.6.1.\n",
            encoding="utf-8",
        )
        catalog = {
            "schema": 1,
            "regions": [{
                "id": REGION, "directory": "gorgan", "name": "گرگان", "date": "2026-12-05",
                "bounds": [54.32, 36.75, 54.55, 36.93], "margin": 0.01,
                "assetBytes": sum(entry["bytes"] for entry in files.values()),
            }],
        }
        (stage / "regions.json").write_text(json.dumps(catalog, ensure_ascii=False), encoding="utf-8")
        stage.rename(destination)
    return manifest


def main():
    parser = argparse.ArgumentParser(description="Package the pinned Gorgan graph for the Android preview")
    parser.add_argument("work", type=Path)
    parser.add_argument("destination", type=Path)
    args = parser.parse_args()
    manifest = pack(args.work, args.destination)
    print(json.dumps({"region": manifest["region"], "graph": manifest["graph"],
                      "assetBytes": sum(entry["bytes"] for entry in manifest["files"].values())}))


if __name__ == "__main__":
    main()
