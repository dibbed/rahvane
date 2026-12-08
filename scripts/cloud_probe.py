import argparse
import asyncio
import json
import math
import os
from pathlib import Path
from time import perf_counter

import httpx

from rahvane.routing import RouteRequest
from scripts.benchmark import percentiles

LOOPBACK = "http://127.0.0.1:8000"
LOCAL_ENDPOINTS = {LOOPBACK, "http://127.0.0.1:18081"}


def check_routes(body: dict, *, receipts: bool = False) -> int:
    routes = body["routes"]
    scores = body["ranking"]["scores"]
    if not 1 <= len(routes) <= 3 or len(scores) != len(routes):
        raise ValueError("Invalid route count")
    if body["providers"][0]["status"] != "ok":
        raise ValueError("Provider did not succeed")
    if any(
        route["provider"] != "valhalla"
        or not math.isfinite(route["duration_s"]) or route["duration_s"] <= 0
        or not math.isfinite(route["distance_m"]) or route["distance_m"] <= 0
        for route in routes
    ):
        raise ValueError("Invalid route totals")
    if (
        sorted(score["route_index"] for score in scores) != list(range(len(routes)))
        or any(not math.isfinite(score["cost_s"]) or score["cost_s"] <= 0 for score in scores)
        or scores != sorted(scores, key=lambda score: (score["cost_s"], score["route_index"]))
        or body["ranking"]["selection"]["route_index"] != scores[0]["route_index"]
    ):
        raise ValueError("Invalid ranking")
    tokens = body["trip_receipts"]
    if receipts:
        if not isinstance(tokens, list) or len(tokens) != len(routes) or not all(
            isinstance(token, str) and token for token in tokens
        ) or len(set(tokens)) != len(tokens):
            raise ValueError("Invalid receipt count")
    elif tokens is not None:
        raise ValueError("Unexpected receipt")
    return len(routes)


async def measure_batch(
    client: httpx.AsyncClient, cases: list[dict], repeat: int, concurrency: int,
) -> dict:
    if str(client.base_url).rstrip("/") not in LOCAL_ENDPOINTS:
        raise ValueError("Only the disposable loopback API may be load tested")
    if not 1 <= concurrency <= 8 or not 1 <= len(cases) * repeat <= 90:
        raise ValueError("Unsupported test size")

    async def request(body: dict) -> tuple[float, int, int]:
        started = perf_counter()
        response = await client.post("/v1/routes", json=body)
        elapsed = (perf_counter() - started) * 1000
        response.raise_for_status()
        return elapsed, response.status_code, check_routes(response.json())

    planned = cases * repeat
    measurements = []
    start = perf_counter()
    for i in range(0, len(planned), concurrency):
        measurements.extend(await asyncio.gather(*(
            request(body) for body in planned[i:i + concurrency]
        )))
    seconds = perf_counter() - start
    return {
        "requests": len(planned),
        "successful": len(measurements),
        "route_candidates": sum(row[2] for row in measurements),
        "concurrency": concurrency,
        "requests_per_second": round(len(measurements) / seconds, 2),
        "latency": percentiles([row[0] for row in measurements]),
    }


async def probe(cases: list[dict], token: str, *, url: str = LOOPBACK) -> dict:
    if url not in LOCAL_ENDPOINTS:
        raise ValueError("Only a local test endpoint may be used")
    async with httpx.AsyncClient(
        base_url=url, timeout=15, trust_env=False, follow_redirects=False,
        headers={"Authorization": f"Bearer {token}"},
    ) as client:
        for path in ("/health", "/ready"):
            (await client.get(path)).raise_for_status()
        if (await client.post("/v1/routes", json=cases[0],
                              headers={"Authorization": "Bearer invalid"})).status_code != 401:
            raise ValueError("Authorization guard failed")
        if (await client.get("/v1/providers/health",
                             headers={"Authorization": "Bearer invalid"})).status_code != 401:
            raise ValueError("Provider health authorization guard failed")
        health = await client.get("/v1/providers/health")
        health.raise_for_status()
        before = health.json()["providers"]
        if len(before) != 1 or before[0]["provider"] != "valhalla":
            raise ValueError("Unexpected provider configuration")
        if (await client.post("/v1/routes", content=b"x" * 16385)).status_code != 413:
            raise ValueError("Body limit failed")
        if (await client.post("/v1/routes", json={})).status_code != 422:
            raise ValueError("Input validation failed")
        for case in cases:
            response = await client.post("/v1/routes", json={
                **case, "include_trip_receipts": True, "compare_geometry": True,
                "include_guidance": True,
            })
            response.raise_for_status()
            body = response.json()
            check_routes(body, receipts=True)
            index = body["ranking"]["selection"]["route_index"]
            route = body["routes"][index]
            if route["traffic_status"] != "unknown" or route["restrictions_status"] != "unknown":
                raise ValueError("Unverified traffic or restriction claim")
            if body["comparison"] is None or route["guidance"] is None:
                raise ValueError("Missing opt-in comparison or guidance")
            start = {"consent": True, "provider": "valhalla", "predicted_s": route["duration_s"],
                     "prediction_receipt": body["trip_receipts"][index]}
            response = await client.post("/v1/trips", json=start)
            response.raise_for_status()
            trip = response.json()
            if (await client.post("/v1/trips", json=start)).status_code != 409:
                raise ValueError("Receipt replay accepted")
            response = await client.delete(
                "/v1/trips/" + trip["trip_id"], headers={"X-Trip-Token": trip["trip_token"]},
            )
            if response.status_code != 204:
                raise ValueError("Synthetic trip cleanup failed")
        batches = [await measure_batch(client, cases, 10, c) for c in (1, 4, 8)]
        health = await client.get("/v1/providers/health")
        health.raise_for_status()
        after = health.json()["providers"]
        expected = len(cases) + sum(batch["successful"] for batch in batches)
        if (
            health.headers.get("Cache-Control") != "no-store"
            or len(after) != 1 or after[0]["provider"] != "valhalla"
            or after[0]["completed"] - before[0]["completed"] != expected
            or after[0]["circuit"] != "closed" or after[0]["last_status"] != "ok"
            or after[0]["inflight"] != 0
            or after[0]["blocked"] != before[0]["blocked"]
            or after[0]["cancelled"] != before[0]["cancelled"]
        ):
            raise ValueError("Provider health accounting did not match successful route calls")
        return {
            "protocol_cases": len(cases),
            "real_travel_observations": 0,
            "batches": batches,
            "provider_health": after,
        }


def main():
    parser = argparse.ArgumentParser(description="Cloud-runner loopback HTTP protocol and load checks")
    parser.add_argument("--cases", required=True, type=Path)
    parser.add_argument("--url", choices=sorted(LOCAL_ENDPOINTS), default=LOOPBACK)
    args = parser.parse_args()
    token = os.environ.get("RAHVANE_ACCESS_TOKEN")
    if not token:
        parser.error("Disposable backend token is required")
    try:
        cases = json.loads(args.cases.read_text(encoding="utf-8"))
        if not isinstance(cases, list) or len(cases) != 3:
            raise ValueError("Use the three pinned public scenarios")
        bodies = [RouteRequest.model_validate(case["request"]).model_dump(mode="json") for case in cases]
        report = asyncio.run(probe(bodies, token, url=args.url))
    except (OSError, ValueError, httpx.HTTPError, KeyError, TypeError, IndexError):
        parser.error("Cloud protocol or HTTP load check failed")
    print(json.dumps(report, indent=2, allow_nan=False))


if __name__ == "__main__":
    main()
