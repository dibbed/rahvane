import math
from typing import Literal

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
    resolved_partial_edges: int
    reported_partial_m: float
    unique_full_edge_m: float


class TraceOverlap(BaseModel):
    scope: Literal["full_edges", "resolved_spans"]
    left: TraceSummary
    right: TraceSummary
    overlap: EdgeOverlap | None


def trace_spans(
    data: dict, graph_id: str, canonical_lengths: dict[int, int] | None = None
) -> tuple[MatchedRoute | None, TraceSummary]:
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
    resolved = 0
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
            partial_m += length_m
            if canonical_lengths is None:
                partial_count += 1
                continue
            full_length = canonical_lengths.get(item.id)
            if type(full_length) is not int or not 1 <= full_length <= 1_000_000:
                raise ValueError("Missing or invalid canonical edge length")
            fraction = item.target_percent_along - item.source_percent_along
            # The serialized length and endpoint fractions have limited precision.
            if abs(length_m - full_length * fraction) > 1 + full_length * 0.002:
                raise ValueError("Canonical length disagrees with trace")
            edges.append(EdgeSpan(
                edge_id=item.id, length_m=full_length,
                start=item.source_percent_along, end=item.target_percent_along,
            ))
            resolved += 1
            continue
        length_m = round(length_m)
        if canonical_lengths is not None and canonical_lengths.get(item.id, length_m) != length_m:
            raise ValueError("Inconsistent canonical edge length")
        if lengths.setdefault(item.id, length_m) != length_m:
            raise ValueError("Inconsistent full edge length")
        edges.append(EdgeSpan(edge_id=item.id, length_m=length_m))

    matched = MatchedRoute(graph_id=graph_id, edges=edges) if edges else None
    return matched, TraceSummary(
        edge_count=len(raw_edges),
        excluded_partial_edges=partial_count,
        resolved_partial_edges=resolved,
        reported_partial_m=partial_m,
        unique_full_edge_m=sum(lengths.values()),
    )


def compare_traces(
    left: dict, right: dict, graph_id: str, *, canonical_lengths: dict[int, int] | None = None
) -> TraceOverlap:
    a, left_summary = trace_spans(left, graph_id, canonical_lengths)
    b, right_summary = trace_spans(right, graph_id, canonical_lengths)
    return TraceOverlap(
        scope="full_edges" if canonical_lengths is None else "resolved_spans",
        left=left_summary,
        right=right_summary,
        overlap=compare_edges(a, b) if a is not None and b is not None else None,
    )
