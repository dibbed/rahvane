import math

from pydantic import BaseModel, ConfigDict, Field

from rahvane.edge_overlap import EdgeOverlap, EdgeSpan, MatchedRoute, compare_edges


class TraceEdge(BaseModel):
    model_config = ConfigDict(allow_inf_nan=False)
    id: int = Field(ge=0, le=2**64 - 1, strict=True)
    length: float = Field(ge=0, le=1000, strict=True)
    begin_shape_index: int = Field(ge=0, strict=True)
    end_shape_index: int = Field(ge=0, strict=True)
    source_percent_along: float = Field(default=0, ge=0, le=1, strict=True)
    target_percent_along: float = Field(default=1, ge=0, le=1, strict=True)


class TraceSummary(BaseModel):
    edge_count: int
    excluded_partial_edges: int
    reported_partial_m: float
    unique_full_edge_m: float


class TraceOverlap(BaseModel):
    left: TraceSummary
    right: TraceSummary
    overlap: EdgeOverlap | None


def full_edges(data: dict, graph_id: str) -> tuple[MatchedRoute | None, TraceSummary]:
    if not graph_id or len(graph_id) > 128:
        raise ValueError("A graph snapshot identifier is required")
    if data.get("units") != "kilometers" or data.get("alternate_paths") != []:
        raise ValueError("Expected one kilometer-based trace")
    raw_edges = data.get("edges")
    if not isinstance(raw_edges, list) or not 1 <= len(raw_edges) <= 20_000:
        raise ValueError("Invalid trace edge count")
    edges = []
    lengths = {}
    partial_count = 0
    partial_m = 0.0
    previous_end = 0
    for raw in raw_edges:
        item = TraceEdge.model_validate(raw)
        if (
            item.begin_shape_index != previous_end
            or item.end_shape_index <= item.begin_shape_index
            or item.source_percent_along >= item.target_percent_along
        ):
            raise ValueError("Discontinuous or invalid edge span")
        previous_end = item.end_shape_index
        length_m = item.length * 1000
        if not math.isclose(length_m, round(length_m), rel_tol=0, abs_tol=1e-6):
            raise ValueError("Unexpected trace length precision")
        # Valhalla serializes trimmed length, not canonical length.
        if {"source_percent_along", "target_percent_along"} & item.model_fields_set:
            partial_count += 1
            partial_m += length_m
            continue
        length_m = round(length_m)
        if lengths.setdefault(item.id, length_m) != length_m:
            raise ValueError("Inconsistent full edge length")
        edges.append(EdgeSpan(edge_id=item.id, length_m=length_m))

    matched = MatchedRoute(graph_id=graph_id, edges=edges) if edges else None
    return matched, TraceSummary(
        edge_count=len(raw_edges),
        excluded_partial_edges=partial_count,
        reported_partial_m=partial_m,
        unique_full_edge_m=sum(lengths.values()),
    )


def compare_traces(left: dict, right: dict, graph_id: str) -> TraceOverlap:
    a, left_summary = full_edges(left, graph_id)
    b, right_summary = full_edges(right, graph_id)
    return TraceOverlap(
        left=left_summary,
        right=right_summary,
        overlap=compare_edges(a, b) if a is not None and b is not None else None,
    )
