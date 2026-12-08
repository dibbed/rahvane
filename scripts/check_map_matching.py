import argparse
import asyncio
import math
import os

import httpx

from rahvane.map_matching import MatchRequest
from rahvane.routing import distance_m


def synthetic_request(shape: list, *, target_samples: int = 24) -> MatchRequest:
    if len(shape) < 3 or not 3 <= target_samples <= 64:
        raise ValueError("Invalid synthetic replay fixture")
    # This is a fixed synthetic replay of public route geometry, not a recorded trip.
    vertices = shape[::max(1, len(shape) // target_samples)]
    if vertices[-1] != shape[-1]:
        vertices.append(shape[-1])
    points = [(p[0] + (i % 3 - 1) * 0.000035,
               p[1] + (i % 2 - 0.5) * 0.00006) for i, p in enumerate(vertices)]
    elapsed = 1000
    samples = []
    for i, (lon, lat) in enumerate(points):
        if i:
            elapsed += max(1000, math.ceil(distance_m(points[i - 1], points[i]) / 30 * 1000))
        samples.append({"point": {"lat": lat, "lon": lon},
                        "accuracy_m": 15, "elapsed_ms": elapsed})
    return MatchRequest(consent=True, samples=samples)


async def run(
    base: str, origin: list[float], destination: list[float], token: str, expected: str,
    *, target_samples: int = 24,
):
    async with httpx.AsyncClient(
        base_url=base, headers={"Authorization": "Bearer " + token},
        timeout=15, trust_env=False, follow_redirects=False,
    ) as client:
        response = await client.post("/v1/routes", json={
            "origin": dict(zip(("lat", "lon"), origin, strict=True)),
            "destination": dict(zip(("lat", "lon"), destination, strict=True)),
            "alternates": 0,
        })
        response.raise_for_status()
        shape = response.json()["routes"][0]["geometry"]
        request = synthetic_request(shape, target_samples=target_samples)
        response = await client.post("/v1/match", json=request.model_dump())
        response.raise_for_status()
        result = response.json()
        if result["status"] != expected:
            raise RuntimeError("Unexpected status for the fixed synthetic replay")
        if expected == "candidate":
            if len(result["points"]) != len(request.samples):
                raise RuntimeError("Incomplete candidate")
            print(f"map_match_status=candidate samples={len(request.samples)} "
                  f"max_offset_m={max(p['offset_m'] for p in result['points']):.3f}")
        else:
            if result["points"]:
                raise RuntimeError("Uncertain result exposed partial matches")
            print(f"map_match_status=uncertain samples={len(request.samples)}")


def main():
    parser = argparse.ArgumentParser(description="Synthetic map matching on the local backend")
    parser.add_argument("--url", required=True, choices=["http://127.0.0.1:8000", "http://127.0.0.1:18081"])
    parser.add_argument("--origin", required=True, type=float, nargs=2)
    parser.add_argument("--destination", required=True, type=float, nargs=2)
    parser.add_argument("--expected", choices=["candidate", "uncertain"], default="candidate")
    parser.add_argument("--target-samples", type=int, default=24)
    args = parser.parse_args()
    token = os.environ.get("RAHVANE_ACCESS_TOKEN")
    if not token:
        parser.error("Set the disposable local backend token")
    try:
        asyncio.run(run(args.url, args.origin, args.destination, token, args.expected,
                        target_samples=args.target_samples))
    except (httpx.HTTPError, ValueError, RuntimeError, KeyError, IndexError):
        parser.error("Local synthetic map matching check failed")


if __name__ == "__main__":
    main()
