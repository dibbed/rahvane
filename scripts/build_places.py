import argparse
import json
from pathlib import Path

from pydantic import ValidationError

from rahvane.places import MAX_PLACES, NUMBER_TOKEN, Place, PlaceIndex, normalize_name

MAX_INPUT_BYTES = 64_000_000


def features(path: Path):
    with path.open("rb") as file:
        data = file.read(MAX_INPUT_BYTES + 1)
    if len(data) > MAX_INPUT_BYTES:
        raise ValueError("GeoJSON input is too large")
    collection = json.loads(data)
    if collection.get("type") != "FeatureCollection":
        raise ValueError("Expected a feature collection")
    return collection["features"]


def build_index(points: Path, roads: Path, *, addresses: Path | None = None) -> list[Place]:
    rows = []
    seen = set()
    inputs = [(points, "point"), (roads, "road")]
    if addresses is not None:
        inputs.append((addresses, "address"))
    for path, kind in inputs:
        for feature in features(path):
            props = feature.get("properties") or {}
            geometry = feature.get("geometry") or {}
            names = [
                props.get(key) for key in ("name:fa", "name", "name:en", "alt_name")
            ]
            names = list(dict.fromkeys(
                name.strip() for name in names
                if isinstance(name, str) and 0 < len(name.strip()) <= 200 and normalize_name(name)
            ))
            if kind == "address":
                street, number = props.get("addr:street"), props.get("addr:housenumber")
                if not isinstance(street, str) or not isinstance(number, str):
                    continue
                street, number = street.strip(), number.strip()
                if not normalize_name(street) or not NUMBER_TOKEN.fullmatch(normalize_name(number)):
                    continue
                names = [f"{street} پلاک {number}", f"{street} {number}"]
                if any(len(name) > 200 for name in names):
                    continue
            if not names:
                continue
            coordinates = geometry.get("coordinates")
            if kind == "road":
                if geometry.get("type") != "LineString" or not coordinates:
                    continue
                coordinates = coordinates[len(coordinates) // 2]
            elif geometry.get("type") != "Point":
                continue
            if not isinstance(coordinates, list) or len(coordinates) != 2:
                continue
            lon, lat = coordinates
            try:
                place = Place(
                    name=names[0], aliases=names[1:], kind=kind, point={"lon": lon, "lat": lat}
                )
            except ValidationError:
                continue
            # Keep distinct locations rather than merging similarly named places.
            key = (normalize_name(place.name), place.kind, place.point.lat, place.point.lon)
            if key not in seen:
                rows.append(place)
                seen.add(key)
            if len(rows) > MAX_PLACES:
                raise ValueError("Extract exceeds the local index limit")
    return rows


def main():
    parser = argparse.ArgumentParser(description="Build a local OSM name index")
    parser.add_argument("--points", type=Path, required=True)
    parser.add_argument("--roads", type=Path, required=True)
    parser.add_argument("--addresses", type=Path, help="Optional explicitly tagged address points")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    rows = build_index(args.points, args.roads, addresses=args.addresses)
    payload = [row.model_dump(mode="json") for row in rows]
    PlaceIndex(payload)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(payload, ensure_ascii=False), encoding="utf-8")
    print(f"Indexed {len(rows)} named OSM features")


if __name__ == "__main__":
    main()
