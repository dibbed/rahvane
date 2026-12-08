from collections import defaultdict

from pydantic import BaseModel, ConfigDict, Field, model_validator


class EdgeSpan(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True, allow_inf_nan=False)
    edge_id: int = Field(ge=0, le=2**64 - 1, strict=True)
    length_m: float = Field(ge=0.001, le=1_000_000, strict=True)
    start: float = Field(default=0, ge=0, le=1, strict=True)
    end: float = Field(default=1, ge=0, le=1, strict=True)

    @model_validator(mode="after")
    def ordered_span(self):
        if self.end - self.start < 1e-12:
            raise ValueError("Edge span must follow the directed edge")
        return self


class MatchedRoute(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True)
    graph_id: str = Field(min_length=1, max_length=128)
    edges: tuple[EdgeSpan, ...] = Field(min_length=1, max_length=20_000)


class EdgeOverlap(BaseModel):
    shared_m: float
    left_m: float
    right_m: float
    left_coverage: float
    right_coverage: float
    jaccard: float


Interval = tuple[float, float]


def merge_intervals(intervals: list[Interval]) -> list[Interval]:
    merged: list[Interval] = []
    for start, end in sorted(intervals):
        if merged and start <= merged[-1][1]:
            merged[-1] = (merged[-1][0], max(end, merged[-1][1]))
        else:
            merged.append((start, end))
    return merged


def shared_fraction(left: list[Interval], right: list[Interval]) -> float:
    i = j = 0
    shared = 0.0
    while i < len(left) and j < len(right):
        a, b = left[i]
        c, d = right[j]
        shared += max(0.0, min(b, d) - max(a, c))
        if b <= d:
            i += 1
        else:
            j += 1
    return shared


def coverage(route: MatchedRoute, lengths: dict[int, float]) -> dict[int, list[Interval]]:
    spans: dict[int, list[Interval]] = defaultdict(list)
    for edge in route.edges:
        if lengths.setdefault(edge.edge_id, edge.length_m) != edge.length_m:
            raise ValueError("Inconsistent edge length within graph")
        spans[edge.edge_id].append((edge.start, edge.end))
    return {edge_id: merge_intervals(intervals) for edge_id, intervals in spans.items()}


def compare_edges(left: MatchedRoute, right: MatchedRoute) -> EdgeOverlap:
    if left.graph_id != right.graph_id:
        raise ValueError("Routes must use the same graph snapshot")
    lengths: dict[int, float] = {}
    a = coverage(left, lengths)
    b = coverage(right, lengths)

    def total(spans: dict[int, list[Interval]]) -> float:
        return sum(
            lengths[edge_id] * sum(end - start for start, end in intervals)
            for edge_id, intervals in spans.items()
        )

    left_m = total(a)
    right_m = total(b)
    shared = sum(
        lengths[edge_id] * shared_fraction(a[edge_id], b[edge_id])
        for edge_id in a.keys() & b.keys()
    )
    shared = min(shared, left_m, right_m)
    return EdgeOverlap(
        shared_m=shared,
        left_m=left_m,
        right_m=right_m,
        left_coverage=shared / left_m,
        right_coverage=shared / right_m,
        jaccard=shared / (left_m + right_m - shared),
    )


class SegmentSupport(BaseModel):
    edge_id: int
    start: float
    end: float
    length_m: float
    route_indices: list[int]


class SegmentAnalysis(BaseModel):
    graph_id: str
    unique_m: float
    shared_m: float
    support_m: dict[int, float]
    segments: list[SegmentSupport]


def analyze_segments(routes: list[MatchedRoute]) -> SegmentAnalysis:
    if not 1 <= len(routes) <= 6 or sum(len(route.edges) for route in routes) > 20_000:
        raise ValueError("Unsupported segment analysis size")
    graph_id = routes[0].graph_id
    if any(route.graph_id != graph_id for route in routes):
        raise ValueError("Routes must use the same graph snapshot")
    lengths: dict[int, float] = {}
    events = defaultdict(lambda: defaultdict(list))
    for index, route in enumerate(routes):
        for edge_id, intervals in coverage(route, lengths).items():
            for start, end in intervals:
                events[edge_id][start].append((index, True))
                events[edge_id][end].append((index, False))

    segments = []
    support_m: dict[int, float] = defaultdict(float)
    for edge_id, boundaries in sorted(events.items()):
        active = set()
        previous = None
        for position, changes in sorted(boundaries.items()):
            if active and previous is not None:
                length = lengths[edge_id] * (position - previous)
                segments.append(SegmentSupport(
                    edge_id=edge_id, start=previous, end=position,
                    length_m=length, route_indices=sorted(active),
                ))
                support_m[len(active)] += length
            for index, entering in changes:
                if entering:
                    active.add(index)
                else:
                    active.remove(index)
            previous = position

    return SegmentAnalysis(
        graph_id=graph_id, unique_m=sum(support_m.values()),
        shared_m=sum(length for count, length in support_m.items() if count > 1),
        support_m=dict(support_m), segments=segments,
    )
