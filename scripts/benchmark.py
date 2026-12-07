import argparse
import asyncio
import json
import math
import secrets
from collections import Counter
from pathlib import Path
from time import perf_counter
from urllib.parse import urlsplit

import httpx

from rahvane.api import create_app
from rahvane.routing import RouteRequest


def percentiles(values: list[float]) -> dict[str, float] | None:
    if not values:
        return None
    ordered = sorted(values)
    return {
        f"p{p}_ms": round(ordered[math.ceil(p / 100 * len(ordered)) - 1], 3) for p in (50, 95, 99)
    }


def validate_load(url: str, case_count: int, repeat: int, concurrency: int) -> None:
    if not 1 <= concurrency <= 8:
        raise ValueError("Concurrency must be between 1 and 8")
    if concurrency > 1:
        target = urlsplit(url)
        if target.scheme != "http" or target.hostname not in {"127.0.0.1", "::1"}:
            raise ValueError("Concurrent benchmarks require a loopback HTTP endpoint")
        if case_count * repeat > 120:
            raise ValueError("Concurrent runs are limited to 120 requests")


async def benchmark(url: str, cases: list[dict], repeat: int, concurrency: int = 1) -> dict:
    validate_load(url, len(cases), repeat, concurrency)
    token = secrets.token_urlsafe(32)
    app = create_app(token=token, valhalla_url=url)
    requests = [(case["name"], RouteRequest.model_validate(case["request"])) for case in cases]
    headers = {"Authorization": f"Bearer {token}"}
    planned = requests * repeat

    async def measure(client: httpx.AsyncClient, name: str, request: RouteRequest) -> dict:
        start = perf_counter()
        response = await client.post("/v1/routes", json=request.model_dump(), headers=headers)
        elapsed = (perf_counter() - start) * 1000
        body = response.json()
        if response.status_code == 503:
            body = body["detail"]
        return {
            "scenario": name,
            "http_status": response.status_code,
            "elapsed_ms": round(elapsed, 3),
            "providers": body.get("providers", []),
            "routes": [
                {
                    "provider": r["provider"],
                    "distance_m": r["distance_m"],
                    "duration_s": r["duration_s"],
                }
                for r in body.get("routes", [])
            ],
        }

    rows = []
    async with (
        app.router.lifespan_context(app),
        httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client,
    ):
        started = perf_counter()
        for start in range(0, len(planned), concurrency):
            batch = planned[start : start + concurrency]
            rows.extend(
                await asyncio.gather(*(measure(client, name, request) for name, request in batch))
            )
        elapsed_s = perf_counter() - started
    success = [row for row in rows if row["http_status"] == 200 and row["routes"]]
    return {
        "requests": len(rows),
        "concurrency": concurrency,
        "wall_time_s": round(elapsed_s, 3),
        "requests_per_second": round(len(rows) / elapsed_s, 2),
        "successful": len(success),
        "status_counts": dict(Counter(str(row["http_status"]) for row in rows)),
        "latency": percentiles([row["elapsed_ms"] for row in rows]),
        "successful_latency": percentiles([row["elapsed_ms"] for row in success]),
        "rows": rows,
    }


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Local routing benchmark")
    parser.add_argument("--url", required=True, help="Trusted, operator-managed Valhalla endpoint")
    parser.add_argument("--cases", required=True, type=Path)
    parser.add_argument("--repeat", type=int, default=5)
    parser.add_argument("--concurrency", type=int, default=1)
    args = parser.parse_args()
    cases = json.loads(args.cases.read_text(encoding="utf-8"))
    if not 1 <= args.repeat <= 100 or not isinstance(cases, list) or not 1 <= len(cases) <= 100:
        parser.error("Use 1 to 100 cases and repetitions")
    try:
        validate_load(args.url, len(cases), args.repeat, args.concurrency)
    except ValueError as exc:
        parser.error(str(exc))
    result = asyncio.run(benchmark(args.url, cases, args.repeat, args.concurrency))
    print(json.dumps(result, indent=2))
    if result["successful"] != result["requests"]:
        raise SystemExit(1)
