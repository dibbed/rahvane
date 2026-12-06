import argparse
import asyncio
import json
import secrets
from time import perf_counter

import httpx

from rahvane.api import create_app


async def check(url: str, origin: list[float], destination: list[float]) -> None:
    token = secrets.token_urlsafe(32)
    app = create_app(token=token, valhalla_url=url)
    body = {
        "origin": {"lat": origin[0], "lon": origin[1]},
        "destination": {"lat": destination[0], "lon": destination[1]},
        "alternates": 1,
    }
    async with (
        app.router.lifespan_context(app),
        httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client,
    ):
        start = perf_counter()
        response = await client.post(
            "/v1/routes", json=body, headers={"Authorization": f"Bearer {token}"}
        )
        elapsed = perf_counter() - start
        response.raise_for_status()
        result = response.json()
        assert result["routes"]
        assert result["providers"][0]["status"] == "ok"
        print(
            json.dumps(
                {
                    "http_status": response.status_code,
                    "elapsed_ms": round(elapsed * 1000, 2),
                    "providers": result["providers"],
                    "routes": [
                        {
                            "distance_m": route["distance_m"],
                            "duration_s": route["duration_s"],
                            "points": len(route["geometry"]),
                            "traffic_status": route["traffic_status"],
                        }
                        for route in result["routes"]
                    ],
                },
                indent=2,
            )
        )


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Check an operator-managed Valhalla instance")
    parser.add_argument("--url", required=True)
    parser.add_argument("--origin", nargs=2, type=float, required=True, metavar=("LAT", "LON"))
    parser.add_argument("--destination", nargs=2, type=float, required=True, metavar=("LAT", "LON"))
    args = parser.parse_args()
    asyncio.run(check(args.url, args.origin, args.destination))
