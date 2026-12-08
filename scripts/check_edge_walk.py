import argparse
import asyncio
import json

import httpx

from rahvane.edge_overlap import analyze_segments
from rahvane.edge_walk import match_route
from rahvane.routing import Point, RouteRequest, Valhalla
from rahvane.trace_overlap import compare_traces, trace_spans


async def check(url: str, graph_id: str, request: RouteRequest, *, segments: bool = False):
    async with httpx.AsyncClient(timeout=10, trust_env=False, follow_redirects=False) as client:
        routes = await Valhalla(client, url).routes(request)
        if len(routes) < 2:
            raise ValueError("Two alternatives are required")
        traces = []
        lengths = {}
        for route in routes[:2]:
            trace, canonical = await match_route(client, url, route.geometry, graph_id)
            traces.append(trace)
            for edge_id, length in canonical.items():
                if lengths.setdefault(edge_id, length) != length:
                    raise ValueError("Canonical lengths differ between traces")
        result = compare_traces(*traces, graph_id, canonical_lengths=lengths)
        output = result.model_dump()
        if segments:
            matched = []
            for trace in traces:
                route, summary = trace_spans(trace, graph_id, lengths)
                if route is None or summary.excluded_partial_edges:
                    raise ValueError("Incomplete directed edge coverage")
                matched.append(route)
            analysis = analyze_segments(matched)
            output["segments"] = analysis.model_dump(exclude={"segments"})
        print(json.dumps(output, indent=2, allow_nan=False))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Check exact edge walks on an unchanged local graph")
    parser.add_argument("--url", required=True)
    parser.add_argument("--graph-id", required=True)
    parser.add_argument("--origin", nargs=2, type=float, required=True)
    parser.add_argument("--destination", nargs=2, type=float, required=True)
    parser.add_argument("--segments", action="store_true", help="Report aggregate directed segment coverage")
    args = parser.parse_args()
    request = RouteRequest(
        origin=Point(lat=args.origin[0], lon=args.origin[1]),
        destination=Point(lat=args.destination[0], lon=args.destination[1]),
    )
    asyncio.run(check(args.url, args.graph_id, request, segments=args.segments))
