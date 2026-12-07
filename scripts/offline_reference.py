"""Measure reference routes on the exact tile directory copied to the Android probe."""

import argparse
import hashlib
import json
import re
from pathlib import Path


def graph_identity(tiles: Path) -> dict[str, int | str]:
    """Hash sorted relative paths and file hashes, without storing the tile inventory."""
    digest = hashlib.sha256()
    tile_count = tile_bytes = 0
    for path in sorted(tiles.rglob("*"), key=lambda entry: entry.relative_to(tiles).as_posix()):
        relative = path.relative_to(tiles).as_posix()
        if path.is_symlink():
            raise ValueError(f"Unexpected graph symlink: {relative}")
        if path.is_dir():
            continue
        if not path.is_file() or not re.fullmatch(r"[0-9]+(?:/[0-9]+)*\.gph", relative):
            raise ValueError(f"Unexpected graph file: {relative}")
        with path.open("rb") as stream:
            file_hash = hashlib.file_digest(stream, "sha256").hexdigest()
        digest.update(f"{relative}\n{file_hash}\n".encode("ascii"))
        tile_count += 1
        tile_bytes += path.stat().st_size
    if not tile_count or not tile_bytes:
        raise ValueError("The reference graph is empty")
    return {"tileCount": tile_count, "tileBytes": tile_bytes, "sha256": digest.hexdigest()}


def main() -> None:
    from valhalla import Actor, ValhallaError, __version__

    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("fixture", type=Path, help="directory with config.json, routes.json and tiles/")
    args = parser.parse_args()
    fixture = args.fixture.resolve()
    config = json.loads((fixture / "config.json").read_text(encoding="utf-8"))
    mjolnir = config["mjolnir"]
    mjolnir["tile_dir"] = str(fixture / "tiles")
    for option in ("tile_extract", "tile_url", "admin", "timezone", "traffic_extract"):
        mjolnir.pop(option, None)
    graph = graph_identity(fixture / "tiles")
    engine = Actor(config)
    scenarios = json.loads((fixture / "routes.json").read_text(encoding="utf-8"))
    try:
        engine.route({"locations": scenarios["outside"], "costing": "auto", "units": "km"})
    except ValhallaError as error:
        if error.code != 171:
            raise
        outside_code = error.code
    else:
        raise ValueError("Reference engine unexpectedly routed the outside case")
    summaries = []
    for locations in scenarios["inside"]:
        trip = engine.route({"locations": locations, "costing": "auto", "units": "km"})["trip"]
        shape = trip["legs"][0]["shape"]
        if not shape or trip["summary"]["length"] <= 0:
            raise ValueError("Reference engine returned an empty route")
        summaries.append({
            "sha256": hashlib.sha256(shape.encode("ascii")).hexdigest(),
            "lengthKm": trip["summary"]["length"],
            "timeSeconds": trip["summary"]["time"],
        })
    (fixture / "linux-reference.json").write_text(
        json.dumps({
            "engineVersion": __version__,
            "graph": graph,
            "outsideCode": outside_code,
            "routes": summaries,
        }),
        encoding="utf-8",
    )


if __name__ == "__main__":
    main()