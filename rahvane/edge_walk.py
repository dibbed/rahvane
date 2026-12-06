import json

import httpx

from rahvane.routing import Coordinate
from rahvane.trace_overlap import TraceEdge, trace_spans


async def post_json(client: httpx.AsyncClient, url: str, payload: dict):
    body = bytearray()
    async with client.stream("POST", url, json=payload, follow_redirects=False) as response:
        response.raise_for_status()
        async for chunk in response.aiter_bytes():
            body.extend(chunk)
            if len(body) > 8_000_000:
                raise ValueError("Oversized Valhalla response")
    return json.loads(body)


def locate_length(data: list, edge_id: int) -> int:
    if not isinstance(data, list) or len(data) != 1 or not isinstance(data[0], dict):
        raise ValueError("Invalid locate response")
    lengths = set()
    for key in ("edges", "filtered_edges"):
        candidates = data[0].get(key, [])
        if not isinstance(candidates, list):
            raise TypeError("Invalid locate candidates")
        for candidate in candidates:
            if candidate.get("edge_id", {}).get("value") != edge_id:
                continue
            length = candidate["edge"]["geo_attributes"]["length"]
            if type(length) is not int or not 1 <= length <= 1_000_000:
                raise ValueError("Invalid canonical length")
            lengths.add(length)
    if len(lengths) != 1:
        raise ValueError("Missing or inconsistent directed edge in locate response")
    return lengths.pop()


async def match_route(
    client: httpx.AsyncClient, url: str, geometry: list[Coordinate], graph_id: str
) -> tuple[dict, dict[int, int]]:
    if not 2 <= len(geometry) <= 20_000:
        raise ValueError("Unsupported shape size")
    url = url.rstrip("/")
    shape = [{"lat": lat, "lon": lon} for lon, lat in geometry]
    trace = await post_json(client, url + "/trace_attributes", {
        "shape": shape, "costing": "auto", "shape_match": "edge_walk", "units": "kilometers",
        "filters": {"action": "include", "attributes": [
            "edge.id", "edge.length", "edge.begin_shape_index", "edge.end_shape_index"
        ]},
    })
    if not isinstance(trace, dict):
        raise TypeError("Invalid trace")
    trace_spans(trace, graph_id)
    edges = [TraceEdge.model_validate(raw) for raw in trace["edges"]]
    if edges[-1].end_shape_index != len(shape) - 1:
        raise ValueError("Trace does not cover the entire shape")
    lengths = {}
    for i, edge in enumerate(edges):
        fields = edge.model_fields_set
        source = "source_percent_along" in fields
        target = "target_percent_along" in fields
        if not source and not target:
            continue
        if (source and i != 0) or (target and i != len(edges) - 1):
            raise ValueError("Unexpected interior partial edge")
        point = shape[0] if source else shape[-1]
        located = await post_json(client, url + "/locate", {
            "locations": [point], "costing": "auto", "verbose": True,
        })
        length = locate_length(located, edge.id)
        if lengths.setdefault(edge.id, length) != length:
            raise ValueError("Inconsistent canonical edge length")
    trace_spans(trace, graph_id, lengths)
    return trace, lengths
