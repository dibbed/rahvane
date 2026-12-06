import argparse
import asyncio
import json
import math
import secrets
from collections import Counter
from pathlib import Path
from time import perf_counter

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


async def benchmark(url: str, cases: list[dict], repeat: int) -> dict:
    token = secrets.token_urlsafe(32)
    app = create_app(token=token, valhalla_url=url)
    requests = [(case["name"], RouteRequest.model_validate(case["request"])) for case in cases]
    rows = []
    async with (
        app.router.lifespan_context(app),
        httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client,
    ):
        for _ in range(repeat):
            for name, request in requests:
                start = perf_counter()
                response = await client.post(
                    "/v1/routes",
                    json=request.model_dump(),
                    headers={"Authorization": f"Bearer {token}"},
                )
                elapsed = (perf_counter() - start) * 1000
                body = response.json()
                if response.status_code == 503:
                    body = body["detail"]
                rows.append(
                    {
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
                )
    success = [row for row in rows if row["http_status"] == 200 and row["routes"]]
    return {
        "requests": len(rows),
        "successful": len(success),
        "status_counts": dict(Counter(str(row["http_status"]) for row in rows)),
        "latency": percentiles([row["elapsed_ms"] for row in rows]),
        "successful_latency": percentiles([row["elapsed_ms"] for row in success]),
        "rows": rows,
    }


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Sequential local routing benchmark")
    parser.add_argument("--url", required=True, help="Trusted, operator-managed Valhalla endpoint")
    parser.add_argument("--cases", required=True, type=Path)
    parser.add_argument("--repeat", type=int, default=5)
    args = parser.parse_args()
    cases = json.loads(args.cases.read_text(encoding="utf-8"))
    if not 1 <= args.repeat <= 100 or not isinstance(cases, list) or not 1 <= len(cases) <= 100:
        parser.error("Use 1 to 100 cases and repetitions")
    result = asyncio.run(benchmark(args.url, cases, args.repeat))
    print(json.dumps(result, indent=2))
    if result["successful"] != result["requests"]:
        raise SystemExit(1)
