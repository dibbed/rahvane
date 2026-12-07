import asyncio
from typing import Literal

import httpx
from pydantic import BaseModel, ConfigDict, Field, model_validator

from rahvane.edge_walk import post_json
from rahvane.routing import Point, distance_m


class GpsSample(BaseModel):
    model_config = ConfigDict(extra="forbid", allow_inf_nan=False)
    point: Point
    accuracy_m: float = Field(ge=1, le=30, strict=True)
    elapsed_ms: int = Field(ge=0, le=2**63 - 1, strict=True)


class MatchRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    consent: bool = Field(strict=True)
    samples: list[GpsSample] = Field(min_length=3, max_length=64)

    @model_validator(mode="after")
    def validate_window(self):
        if not self.consent:
            raise ValueError("Explicit consent is required")
        if self.samples[-1].elapsed_ms - self.samples[0].elapsed_ms > 300_000:
            raise ValueError("Sample window too long")
        for a, b in zip(self.samples, self.samples[1:]):
            gap = b.elapsed_ms - a.elapsed_ms
            if not 1 <= gap <= 15_000:
                raise ValueError("Invalid sample interval")
            distance = distance_m((a.point.lon, a.point.lat), (b.point.lon, b.point.lat))
            if distance > gap / 1000 * 55 + a.accuracy_m + b.accuracy_m:
                raise ValueError("Implausible sample displacement")
        return self


class MatchedPoint(BaseModel):
    point: Point
    edge_id: str
    offset_m: float = Field(ge=0, le=60)


class MatchResult(BaseModel):
    status: Literal["candidate", "uncertain"]
    points: list[MatchedPoint] = Field(default_factory=list)


class EnginePoint(BaseModel):
    model_config = ConfigDict(allow_inf_nan=False)
    lat: float = Field(ge=-90, le=90, strict=True)
    lon: float = Field(ge=-180, le=180, strict=True)
    type: Literal["matched"]
    edge_index: int = Field(ge=0, strict=True)
    distance_along_edge: float = Field(ge=0, le=1, strict=True)
    distance_from_trace_point: float = Field(ge=0, le=60, strict=True)
    begin_route_discontinuity: Literal[False] = False
    end_route_discontinuity: Literal[False] = False


def parse_match(data: dict, request: MatchRequest) -> MatchResult:
    uncertain = MatchResult(status="uncertain")
    try:
        if data["units"] != "kilometers" or data["alternate_paths"] != []:
            return uncertain
        edges, raw = data["edges"], data["matched_points"]
        if not isinstance(edges, list) or not 1 <= len(edges) <= 20_000:
            return uncertain
        if not isinstance(raw, list) or len(raw) != len(request.samples):
            return uncertain
        points = []
        previous = (-1, 0.0)
        for sample, item in zip(request.samples, raw, strict=True):
            matched = EnginePoint.model_validate(item)
            progress = (matched.edge_index, matched.distance_along_edge)
            if progress < previous or matched.edge_index >= len(edges):
                return uncertain
            previous = progress
            edge_id = edges[matched.edge_index]["id"]
            if type(edge_id) is not int or not 0 <= edge_id < 2**64:
                return uncertain
            offset = distance_m(
                (sample.point.lon, sample.point.lat), (matched.lon, matched.lat)
            )
            if offset > max(15, 2 * sample.accuracy_m):
                return uncertain
            if abs(offset - matched.distance_from_trace_point) > 2:
                return uncertain
            points.append(MatchedPoint(
                point=Point(lat=matched.lat, lon=matched.lon),
                edge_id=str(edge_id), offset_m=offset,
            ))
        return MatchResult(status="candidate", points=points)
    except (ValueError, KeyError, TypeError, AttributeError):
        return uncertain


async def match_trace(
    client: httpx.AsyncClient, url: str, request: MatchRequest
) -> MatchResult:
    accuracy = max(sample.accuracy_m for sample in request.samples)
    async with asyncio.timeout(5):
        data = await post_json(client, url.rstrip("/") + "/trace_attributes", {
            "shape": [sample.point.model_dump() for sample in request.samples],
            "costing": "auto", "shape_match": "map_snap", "units": "kilometers",
            "trace_options": {"gps_accuracy": accuracy, "search_radius": max(30, 2 * accuracy)},
            "filters": {"action": "include", "attributes": [
                "edge.id", "matched.point", "matched.type", "matched.edge_index",
                "matched.distance_along_edge", "matched.distance_from_trace_point",
                "matched.begin_route_discontinuity", "matched.end_route_discontinuity",
            ]},
        })
    return parse_match(data, request)
