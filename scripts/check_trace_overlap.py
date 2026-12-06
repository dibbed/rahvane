import argparse
import json
from pathlib import Path

from rahvane.trace_overlap import compare_traces


def main():
    parser = argparse.ArgumentParser(description="Compare two local Valhalla edge-walk traces")
    parser.add_argument("--input", type=Path, required=True)
    parser.add_argument("--graph-id", required=True, help="Common graph snapshot label")
    args = parser.parse_args()
    try:
        if args.input.stat().st_size > 8_000_000:
            raise ValueError("Trace file too large")
        traces = json.loads(args.input.read_bytes())
        if not isinstance(traces, list) or len(traces) != 2:
            raise ValueError("Expected two traces")
        if not all(isinstance(trace, dict) for trace in traces):
            raise ValueError("Expected trace objects")
        report = compare_traces(*traces, args.graph_id)
    except (OSError, ValueError):
        parser.error("Cannot compare traces; check the input and common graph snapshot.")
    print(json.dumps(report.model_dump(), indent=2, allow_nan=False))


if __name__ == "__main__":
    main()
