"""Opt-in, single-request smoke test of an official provider contract."""

import argparse
import asyncio
import json
import os

import httpx

from rahvane.balad import BaladSearch
from rahvane.neshan import Neshan
from rahvane.routing import Point, ProviderError, RouteRequest

KEYS = {"neshan": "RAHVANE_NESHAN_API_KEY", "balad": "RAHVANE_BALAD_API_KEY"}


async def probe(client: httpx.AsyncClient, provider: str, key: str | None) -> dict:
    if provider not in KEYS:
        raise ValueError("Unknown provider")
    result = {"provider": provider, "requests": 0}
    if not key or not key.strip():
        return {**result, "status": "missing_key"}
    result["requests"] = 1
    try:
        # Fixed public fixture points, no personal location input.
        async with asyncio.timeout(10):
            if provider == "neshan":
                routes = await Neshan(client, key).routes(RouteRequest(
                    origin={"lat": 36.84, "lon": 54.43},
                    destination={"lat": 36.85, "lon": 54.44},
                    alternates=1,
                ))
                return {**result, "status": "ok", "routes": len(routes)}
            places = await BaladSearch(client, key).search(
                "گرگان", camera=Point(lat=36.84, lon=54.43), limit=3,
            )
            return {**result, "status": "ok" if places.places else "no_candidate",
                    "places": len(places.places), "skipped": places.skipped_count}
    except ProviderError as exc:
        return {**result, "status": exc.status}
    except TimeoutError:
        return {**result, "status": "timeout"}
    except (httpx.HTTPError, ValueError):
        return {**result, "status": "unavailable"}


async def run(provider: str) -> dict:
    async with httpx.AsyncClient(
        timeout=httpx.Timeout(5, connect=3), trust_env=False, follow_redirects=False,
    ) as client:
        return await probe(client, provider, os.environ.get(KEYS[provider]))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("provider", choices=sorted(KEYS))
    parser.add_argument("--allow-live-request", action="store_true",
                        help="Confirm provider permission for this project and one possibly billable request")
    args = parser.parse_args()
    if not args.allow_live_request:
        parser.error("Live request requires explicit permission and cost approval")
    result = asyncio.run(run(args.provider))
    print(json.dumps(result, allow_nan=False))
    if result["status"] != "ok":
        raise SystemExit(1)


if __name__ == "__main__":
    main()
