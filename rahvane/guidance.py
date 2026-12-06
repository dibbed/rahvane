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


class GuidancePreview(BaseModel):
    country: Literal["IR"] = "IR"
    driving_side: Literal["right"] = "right"
    steps: list[Maneuver] = Field(min_length=2, max_length=1000)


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
    return GuidancePreview(steps=result)
