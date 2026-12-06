from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field

Longitude = Annotated[float, Field(ge=-180, le=180, strict=True)]
Latitude = Annotated[float, Field(ge=-90, le=90, strict=True)]


class Maneuver(BaseModel):
    model_config = ConfigDict(allow_inf_nan=False)
    kind: str = Field(min_length=1, max_length=40, strict=True)
    modifier: str | None = Field(default=None, min_length=1, max_length=40, strict=True)
    location: tuple[Longitude, Latitude]
    distance_m: float = Field(ge=0, le=10_000_000, strict=True)
    duration_s: float = Field(ge=0, le=604_800, strict=True)
    road_name: str = Field(default="", max_length=200, strict=True)
    exit_number: int | None = Field(default=None, ge=1, le=100, strict=True)
    shape_index: int | None = Field(default=None, ge=0, lt=100_000, strict=True)


class GuidancePreview(BaseModel):
    country: Literal["IR"] = "IR"
    driving_side: Literal["right"] = "right"
    steps: list[Maneuver] = Field(min_length=2, max_length=1000)


def shape_anchors(item: dict, steps: list[dict], maneuvers: list[Maneuver]) -> list[int] | None:
    """Only attach progress anchors when the step shapes reconstruct the route."""
    geometry = item["geometry"]["coordinates"]
    points = []
    indices = []
    for index, point in enumerate(geometry):
        coordinate = tuple(point)
        if not points or coordinate != points[-1]:
            points.append(coordinate)
            indices.append(index)
    cursor = 0
    anchors = []
    for step, maneuver in zip(steps, maneuvers, strict=True):
        shape = step.get("geometry")
        if not isinstance(shape, dict) or shape.get("type") != "LineString":
            return None
        raw = shape.get("coordinates")
        if not isinstance(raw, list) or not 1 <= len(raw) <= 100_000:
            return None
        line = []
        for point in raw:
            if not isinstance(point, list) or len(point) != 2 or any(
                type(value) not in (int, float) for value in point
            ):
                return None
            coordinate = tuple(point)
            if not line or line[-1] != coordinate:
                line.append(coordinate)
        if line[0] != maneuver.location or points[cursor:cursor + len(line)] != line:
            return None
        if anchors and indices[cursor] <= anchors[-1]:
            return None
        anchors.append(indices[cursor])
        cursor += len(line) - 1
    if cursor != len(points) - 1:
        return None
    return anchors


def parse_guidance(item: dict) -> GuidancePreview:
    """Preserve engine-declared maneuvers; this is not field-verified guidance."""
    legs = item["legs"]
    if not isinstance(legs, list) or len(legs) != 1:
        raise ValueError("Expected one route leg")
    leg = legs[0]
    admins = leg["admins"]
    if not isinstance(admins, list) or not admins or any(
        admin.get("iso_3166_1") != "IR" for admin in admins
    ):
        raise ValueError("Route country is not qualified")
    steps = leg["steps"]
    if not isinstance(steps, list) or not 2 <= len(steps) <= 1000:
        raise ValueError("Invalid maneuver count")
    result = []
    for step in steps:
        if step["driving_side"] != "right":
            raise ValueError("Unexpected driving side")
        maneuver = step["maneuver"]
        result.append(Maneuver(
            kind=maneuver["type"], modifier=maneuver.get("modifier"),
            location=maneuver["location"], distance_m=step["distance"],
            duration_s=step["duration"], road_name=step.get("name", ""),
            exit_number=maneuver.get("exit"),
        ))
    if result[0].kind != "depart" or result[-1].kind != "arrive":
        raise ValueError("Incomplete maneuver sequence")
    anchors = shape_anchors(item, steps, result)
    if anchors is not None:
        for step, anchor in zip(result, anchors, strict=True):
            step.shape_index = anchor
    return GuidancePreview(steps=result)
