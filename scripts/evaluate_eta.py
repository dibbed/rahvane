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
    args = parser.parse_args()
    try:
        cutoff = datetime.fromisoformat(args.cutoff)
        rows = TypeAdapter(list[Observation]).validate_json(args.input.read_bytes())
        report = evaluate(rows, cutoff, args.min_train)
    except (OSError, ValidationError, ValueError):
        # Validation errors can include the original input. Keep trip records out of logs.
        parser.error("Cannot evaluate input; check the observation schema, timestamps and split.")
    print(json.dumps(report.model_dump(mode="json"), indent=2, allow_nan=False))


if __name__ == "__main__":
    main()
