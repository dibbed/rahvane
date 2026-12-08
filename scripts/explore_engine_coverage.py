"""Exploratory routing coverage, not a legality or measured-ETA test."""

import argparse
import asyncio
import json
from collections import Counter
from pathlib import Path
from random import Random

import httpx

from rahvane.routing import ProviderError, RouteRequest, distance_m
from scripts.compare_engines import ENDPOINTS, request_route

BANDS = ((200, 1500), (1500, 4000), (4000, 12000))


def sample_cases(roads: dict, per_band: int = 100) -> list[dict]:
    if not 1 <= per_band <= 100:
        raise ValueError("Unsupported sample size")
    # Use a fixed interior bounding box, away from extract boundaries.
    points = sorted({
        (round(lon, 6), round(lat, 6))
        for feature in roads["features"]
        if feature["geometry"]["type"] == "LineString"
        for lon, lat in feature["geometry"]["coordinates"]
        if 54.34 <= lon <= 54.53 and 36.77 <= lat <= 36.91
    })
    if len(points) < 2:
        raise ValueError("Not enough public road vertices")
    rng = Random(20261208)
    used = set()
    cases = []
    for lo, hi in BANDS:
        count = 0
        for _ in range(100_000):
            a, b = rng.sample(points, 2)
            if (a, b) in used or not lo <= distance_m(a, b) < hi:
                continue
            used.add((a, b))
            count += 1
            cases.append({
                "name": f"{lo}-{hi}-{count:03d}", "band": f"{lo}-{hi}",
                "request": {"origin": {"lon": a[0], "lat": a[1]},
                            "destination": {"lon": b[0], "lat": b[1]}},
            })
            if count == per_band:
                break
        if count != per_band:
            raise ValueError("Insufficient distinct pairs in distance band")
    return cases


async def explore(engine: str, cases: list[dict]) -> dict:
    if len(cases) != 300:
        raise ValueError("Expected 300 distinct exploratory cases")
    rows = []
    async with httpx.AsyncClient(base_url=ENDPOINTS[engine], timeout=10,
                                 trust_env=False, follow_redirects=False) as client:
        for case in cases:
            body = RouteRequest.model_validate(case["request"])
            try:
                route = await request_route(client, engine, body)
                row = {"status": "ok", "distance_m": route.distance_m,
                       "duration_s": route.duration_s}
            except httpx.HTTPStatusError as exc:
                row = {"status": f"http_{exc.response.status_code}"}
            except ProviderError as exc:
                row = {"status": exc.status}
                if exc.reason is not None:
                    row["reason"] = exc.reason
            except (httpx.HTTPError, ValueError, TypeError, KeyError, IndexError) as exc:
                row = {"status": type(exc).__name__}
            rows.append({"name": case["name"], "band": case["band"], **row})
        # Both endpoints are far outside the Gorgan graph. A plausible route must not be returned.
        outside = RouteRequest(origin={"lat": 0, "lon": 0},
                               destination={"lat": 0, "lon": 0.01})
        try:
            await request_route(client, engine, outside)
        except httpx.HTTPStatusError as exc:
            negative = f"http_{exc.response.status_code}"
        except ProviderError as exc:
            negative = exc.status
        except ValueError:
            negative = "invalid_response"
        else:
            negative = "unexpected_route"
    return {
        "engine": engine, "scope": "unlabeled_public_road_pairs",
        "counts": dict(Counter(row["status"] for row in rows)),
        "rejection_reasons": dict(Counter(row["reason"] for row in rows if "reason" in row)),
        "outside_graph": negative, "rows": rows,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--roads", type=Path)
    parser.add_argument("--engine", choices=ENDPOINTS)
    parser.add_argument("--cases", required=True, type=Path)
    args = parser.parse_args()
    if args.roads is not None and args.engine is None:
        cases = sample_cases(json.loads(args.roads.read_text(encoding="utf-8")))
        args.cases.write_text(json.dumps(cases, indent=2), encoding="utf-8")
    elif args.engine and args.roads is None:
        cases = json.loads(args.cases.read_text(encoding="utf-8"))
        report = asyncio.run(explore(args.engine, cases))
        print(json.dumps(report, indent=2, allow_nan=False))
        if not report["counts"].get("ok") or report["outside_graph"] not in {
            "http_400", "http_404", "invalid_response", "no_route",
        }:
            raise SystemExit(1)
    else:
        parser.error("Choose --roads to generate or --engine to evaluate")


if __name__ == "__main__":
    main()
