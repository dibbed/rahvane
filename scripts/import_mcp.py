import argparse
import json
from datetime import datetime
from pathlib import Path

from rahvane.mcp_import import import_summary
from rahvane.neshan import parse_directions
from rahvane.routing import Point, ProviderError, RouteRequest


def main():
    parser = argparse.ArgumentParser(description="Normalize a permitted, saved MCP response")
    parser.add_argument("--source", choices=["balad", "neshan", "neshan-official"], required=True)
    parser.add_argument("--input", type=Path, required=True)
    parser.add_argument("--received-at", required=True, help="Original receipt time with UTC offset")
    parser.add_argument("--origin", nargs=2, type=float, metavar=("LAT", "LON"))
    parser.add_argument("--destination", nargs=2, type=float, metavar=("LAT", "LON"))
    args = parser.parse_args()
    try:
        received_at = datetime.fromisoformat(args.received_at)
        if received_at.utcoffset() is None:
            raise ValueError("Timezone required")
        if args.input.stat().st_size > 8_000_000:
            raise ValueError("Response too large")
        payload = json.loads(args.input.read_bytes())
        if args.source == "neshan-official":
            if args.origin is None or args.destination is None:
                raise ValueError("Original endpoints required")
            request = RouteRequest(
                origin=Point(lat=args.origin[0], lon=args.origin[1]),
                destination=Point(lat=args.destination[0], lon=args.destination[1]),
                alternates=2,
            )
            routes = parse_directions(payload, request, received_at)
            result = {
                "source": args.source,
                "routes": [route.model_dump(mode="json") for route in routes],
            }
        else:
            result = import_summary(args.source, payload, received_at).model_dump(mode="json")
    except (OSError, ValueError, TypeError, ProviderError):
        parser.error("Invalid response, receipt time or original route settings.")
    print(json.dumps(result, indent=2, allow_nan=False))


if __name__ == "__main__":
    main()
