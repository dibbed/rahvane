"""Compare the first driving candidate on three local, disposable engines."""

import argparse
import asyncio
import json
from datetime import UTC, datetime
from pathlib import Path
from time import perf_counter

import httpx

from rahvane.routing import ProviderError, Route, RouteRequest, validate_route
from scripts.benchmark import percentiles
from scripts.cloud_resources import snapshot

ENDPOINTS = {
    "valhalla": "http://127.0.0.1:18002",
    "osrm": "http://127.0.0.1:18003",
    "graphhopper": "http://127.0.0.1:18004",
}


async def request_route(client: httpx.AsyncClient, engine: str, request: RouteRequest) -> Route:
    if str(client.base_url).rstrip("/") != ENDPOINTS[engine]:
        raise ValueError("Benchmark requires the designated loopback endpoint")
    points = [request.origin, request.destination]
    if engine == "valhalla":
        response = await client.post("/route", json={
            "locations": [point.model_dump() for point in points],
            "costing": "auto", "units": "kilometers", "format": "osrm",
            "shape_format": "geojson", "alternates": 0, "steps": False,
        })
    elif engine == "osrm":
        coords = ";".join(f"{point.lon},{point.lat}" for point in points)
        response = await client.get("/route/v1/driving/" + coords, params={
            "alternatives": "false", "steps": "false",
            "geometries": "geojson", "overview": "full",
        })
    else:
        response = await client.get("/route", params=[
            ("profile", "car"), ("points_encoded", "false"),
            ("instructions", "false"), ("way_point_max_distance", "0"),
            *(("point", f"{point.lat},{point.lon}") for point in points),
        ])
    response.raise_for_status()
    if len(response.content) > 8_000_000:
        raise ValueError("Oversized response")
    data = response.json()
    if engine == "graphhopper":
        item = data["paths"][0]
        geometry = item["points"]
        seconds = item["time"] / 1000
    else:
        if data.get("code") != "Ok":
            raise ValueError("Routing failed")
        item = data["routes"][0]
        geometry = item["geometry"]
        seconds = item["duration"]
    if geometry["type"] != "LineString":
        raise ValueError("Expected route LineString")
    route = Route(provider=engine, distance_m=item["distance"], duration_s=seconds,
                  geometry=geometry["coordinates"], received_at=datetime.now(UTC))
    validate_route(route, request)
    return route


async def benchmark(engine: str, cases: list[dict], pid: int, repeat: int = 20) -> dict:
    if not 1 <= repeat <= 20 or len(cases) != 3:
        raise ValueError("Use the three pinned public cases and at most twenty repeats")
    requests = [(row["name"], RouteRequest.model_validate(row["request"])) for row in cases]
    async with httpx.AsyncClient(base_url=ENDPOINTS[engine], timeout=10,
                                 trust_env=False, follow_redirects=False) as client:
        async def measure(name: str, request: RouteRequest) -> dict:
            start = perf_counter()
            try:
                route = await request_route(client, engine, request)
                return {
                    "case": name, "status": "ok", "distance_m": route.distance_m,
                    "duration_s": route.duration_s, "vertices": len(route.geometry),
                    "elapsed_ms": (perf_counter() - start) * 1000,
                }
            except (httpx.HTTPError, ValueError, TypeError, KeyError, IndexError, ProviderError) as exc:
                return {"case": name, "status": type(exc).__name__,
                        "elapsed_ms": (perf_counter() - start) * 1000}

        initial = [await measure(name, body) for name, body in requests]
        batches = []
        for concurrency in (1, 4, 8):
            planned = requests * repeat
            before = snapshot(pid)
            start = perf_counter()
            rows = []
            for i in range(0, len(planned), concurrency):
                rows.extend(await asyncio.gather(*(
                    measure(name, body) for name, body in planned[i:i + concurrency]
                )))
            elapsed = perf_counter() - start
            after = snapshot(pid)
            successes = [row for row in rows if row["status"] == "ok"]
            batches.append({
                "concurrency": concurrency, "attempted": len(rows),
                "successful": len(successes),
                "successful_per_second": round(len(successes) / elapsed, 3),
                "latency": percentiles([row["elapsed_ms"] for row in rows]),
                "successful_latency": percentiles([row["elapsed_ms"] for row in successes]),
                "resources_before": before, "resources_after": after, "rows": rows,
            })
    return {"engine": engine, "first_requests": initial, "batches": batches}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--engine", required=True, choices=ENDPOINTS)
    parser.add_argument("--pid", required=True, type=int)
    parser.add_argument("--cases", required=True, type=Path)
    args = parser.parse_args()
    cases = json.loads(args.cases.read_text(encoding="utf-8"))
    report = asyncio.run(benchmark(args.engine, cases, args.pid))
    print(json.dumps(report, indent=2, allow_nan=False))
    if (any(row["status"] != "ok" for row in report["first_requests"])
            or any(batch["successful"] != batch["attempted"] for batch in report["batches"])):
        raise SystemExit(1)


if __name__ == "__main__":
    main()
