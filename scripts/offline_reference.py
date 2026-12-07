"""Measure reference routes on the exact tile directory copied to the Android probe."""

import argparse
import hashlib
import json
from pathlib import Path


def main() -> None:
    from valhalla import Actor, __version__

    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("fixture", type=Path, help="directory with config.json, routes.json and tiles/")
    args = parser.parse_args()
    fixture = args.fixture.resolve()
    config = json.loads((fixture / "config.json").read_text(encoding="utf-8"))
    mjolnir = config["mjolnir"]
    mjolnir["tile_dir"] = str(fixture / "tiles")
    for option in ("tile_extract", "tile_url", "admin", "timezone", "traffic_extract"):
        mjolnir.pop(option, None)
    engine = Actor(config)
    scenarios = json.loads((fixture / "routes.json").read_text(encoding="utf-8"))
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
        json.dumps({"engineVersion": __version__, "routes": summaries}), encoding="utf-8"
    )


if __name__ == "__main__":
    main()