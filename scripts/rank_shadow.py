import argparse
import json
from pathlib import Path

from pydantic import TypeAdapter, ValidationError

from rahvane.evaluation import EvaluationReport
from rahvane.ranking import rank_shadow_routes
from rahvane.routing import Route


def read_bounded(path: Path, limit: int) -> bytes:
    with path.open("rb") as file:
        body = file.read(limit + 1)
    if len(body) > limit:
        raise ValueError("Input file too large")
    return body


def main():
    parser = argparse.ArgumentParser(description="Offline experimental route ranking")
    parser.add_argument("--routes", type=Path, required=True, help="Local array of normalized route candidates")
    parser.add_argument("--evaluation", type=Path, required=True, help="Local aggregate ETA evaluation report")
    parser.add_argument("--distance-penalty", type=float, default=0)
    parser.add_argument("--uncertainty-weight", type=float, default=0)
    args = parser.parse_args()
    try:
        routes = TypeAdapter(list[Route]).validate_json(read_bounded(args.routes, 8_000_000))
        if not 1 <= len(routes) <= 9 or not 0 <= args.distance_penalty <= 300:
            raise ValueError("Invalid candidate count or distance penalty")
        report = EvaluationReport.model_validate_json(read_bounded(args.evaluation, 2_000_000))
        result = rank_shadow_routes(
            routes, report, args.distance_penalty, uncertainty_weight=args.uncertainty_weight
        )
        output = json.dumps(result.model_dump(mode="json"), indent=2, allow_nan=False)
    except (OSError, ValidationError, ValueError):
        parser.error("Cannot rank candidates; check local inputs and parameters.")
    print(output)


if __name__ == "__main__":
    main()
