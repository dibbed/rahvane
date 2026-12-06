import argparse
import json
import math
from pathlib import Path

import httpx

from rahvane.routing import RouteRequest


def positive_number(value):
    return type(value) in (float, int) and math.isfinite(value) and value > 0


def qualify_routes(data: dict, country: str, side: str) -> list[dict]:
    """Check declared metadata, not road legality or maneuver accuracy."""
    if data.get("code") != "Ok":
        raise ValueError("No successful route response")
    routes = data.get("routes")
    if not isinstance(routes, list) or not 1 <= len(routes) <= 3:
        raise ValueError("Unexpected route count")
    result = []
    for route in routes:
        if not positive_number(route.get("distance")) or not positive_number(route.get("duration")):
            raise ValueError("Invalid route totals")
        legs = route.get("legs")
        if not isinstance(legs, list) or not legs:
            raise ValueError("Missing route legs")
        count = 0
        for leg in legs:
            admins = leg.get("admins")
            if not isinstance(admins, list) or not admins or any(
                admin.get("iso_3166_1") != country for admin in admins
            ):
                raise ValueError("Missing or unexpected country metadata")
            steps = leg.get("steps")
            if not isinstance(steps, list) or not 2 <= len(steps) <= 10_000:
                raise ValueError("Missing or invalid step count")
            if any(step.get("driving_side") != side for step in steps):
                raise ValueError("Unexpected driving side")
            if (
                steps[0].get("maneuver", {}).get("type") != "depart"
                or steps[-1].get("maneuver", {}).get("type") != "arrive"
            ):
                raise ValueError("Incomplete maneuver sequence")
            count += len(steps)
        result.append({
            "distance_m": route["distance"], "duration_s": route["duration"], "steps": count
        })
    return result


def check(url: str, cases: list[dict], country: str, side: str) -> list[dict]:
    results = []
    with httpx.Client(timeout=10, trust_env=False, follow_redirects=False) as client:
        for case in cases:
            request = RouteRequest.model_validate(case["request"])
            with client.stream("POST", url.rstrip("/") + "/route", json={
                "locations": [request.origin.model_dump(), request.destination.model_dump()],
                "costing": "auto", "alternates": request.alternates, "units": "kilometers",
                "format": "osrm", "shape_format": "geojson", "steps": True,
            }) as response:
                response.raise_for_status()
                body = bytearray()
                for chunk in response.iter_bytes():
                    body.extend(chunk)
                    if len(body) > 8_000_000:
                        raise ValueError("Route response too large")
            results.append({
                "scenario": case["name"],
                "routes": qualify_routes(json.loads(body), country, side),
            })
    return results


def main():
    parser = argparse.ArgumentParser(description="Check country and driving-side metadata")
    parser.add_argument("--url", required=True, help="Trusted local Valhalla endpoint")
    parser.add_argument("--cases", required=True, type=Path)
    parser.add_argument("--country", required=True)
    parser.add_argument("--side", required=True, choices=["left", "right"])
    args = parser.parse_args()
    cases = json.loads(args.cases.read_text(encoding="utf-8"))
    if not isinstance(cases, list) or not 1 <= len(cases) <= 100:
        parser.error("Use 1 to 100 cases")
    results = check(args.url, cases, args.country, args.side)
    print(json.dumps(results, indent=2, allow_nan=False))


if __name__ == "__main__":
    main()
