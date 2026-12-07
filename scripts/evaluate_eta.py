import argparse
import json
from datetime import datetime
from pathlib import Path

from pydantic import TypeAdapter, ValidationError

from rahvane.evaluation import Observation, evaluate


def main():
    parser = argparse.ArgumentParser(description="Offline ETA evaluation on permitted trip data")
    parser.add_argument("--input", type=Path, required=True, help="Local JSON array of observations")
    parser.add_argument("--cutoff", required=True, help="Timezone-aware ISO 8601 timestamp")
    parser.add_argument("--min-train", type=int, default=20)
    parser.add_argument("--bootstrap-samples", type=int, default=0)
    parser.add_argument("--recent-days", type=int, help="Compare a fixed recent training window")
    parser.add_argument("--interval-calibration-days", type=int, help="Reserve a pre-holdout calibration window")
    parser.add_argument("--compare-providers", nargs=2, metavar=("LEFT", "RIGHT"))
    parser.add_argument("--weighted-eta", action="store_true", help="Evaluate experimental paired ETA weights")
    parser.add_argument("--prediction-source", choices=["unverified", "client_reported", "server_issued"])
    args = parser.parse_args()
    try:
        cutoff = datetime.fromisoformat(args.cutoff)
        with args.input.open("rb") as file:
            body = file.read(16_000_001)
        if len(body) > 16_000_000:
            raise ValueError("Observation file exceeds size limit")
        rows = TypeAdapter(list[Observation]).validate_json(body)
        report = evaluate(
            rows, cutoff, args.min_train, bootstrap_samples=args.bootstrap_samples,
            compare_providers=tuple(args.compare_providers) if args.compare_providers else None,
            recent_days=args.recent_days,
            interval_calibration_days=args.interval_calibration_days,
            weighted_eta=args.weighted_eta,
            prediction_source=args.prediction_source,
        )
    except (OSError, ValidationError, ValueError):
        # Validation errors can include the original input. Keep trip records out of logs.
        parser.error("Cannot evaluate input; check the observation schema, timestamps and split.")
    print(json.dumps(report.model_dump(mode="json"), indent=2, allow_nan=False))


if __name__ == "__main__":
    main()
