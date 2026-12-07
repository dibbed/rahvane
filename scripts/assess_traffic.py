import argparse
import json
from datetime import datetime
from pathlib import Path

from pydantic import ValidationError

from rahvane.edge_overlap import MatchedRoute
from rahvane.traffic import TrafficSnapshot, assess_traffic


def read_bounded(path: Path) -> bytes:
    with path.open("rb") as file:
        body = file.read(8_000_001)
    if len(body) > 8_000_000:
        raise ValueError("Input file too large")
    return body


def main():
    parser = argparse.ArgumentParser(description="Assess permitted directed-edge traffic observations offline")
    parser.add_argument("--route", type=Path, required=True)
    parser.add_argument("--snapshot", type=Path, required=True)
    parser.add_argument("--at", required=True, help="Timezone-aware evaluation time")
    args = parser.parse_args()
    try:
        route = MatchedRoute.model_validate_json(read_bounded(args.route))
        snapshot = TrafficSnapshot.model_validate_json(read_bounded(args.snapshot))
        result = assess_traffic(route, snapshot, now=datetime.fromisoformat(args.at))
        output = json.dumps(result.model_dump(mode="json"), indent=2, allow_nan=False)
    except (OSError, ValidationError, ValueError):
        parser.error("Cannot assess inputs; check graph, observation schema and time.")
    print(output)


if __name__ == "__main__":
    main()
