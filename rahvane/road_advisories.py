"""Warning-only rules for synthetic, explicitly matched road notices."""

from dataclasses import dataclass
from datetime import datetime
from typing import Literal

Vehicle = Literal["car", "truck"]
AdvisoryKind = Literal["closure", "restriction", "roadworks"]
Status = Literal["reported", "no_applicable_report", "unknown"]


@dataclass(frozen=True)
class RouteSegment:
    segment_id: str
    direction: str
    vehicle: Vehicle


@dataclass(frozen=True)
class Advisory:
    kind: AdvisoryKind
    segment_id: str | None
    direction: str | None
    vehicle: Literal["car", "truck", "all"] | None
    start: datetime | None
    end: datetime | None


@dataclass(frozen=True)
class Feed:
    valid_until: datetime
    advisories: tuple[Advisory, ...]


@dataclass(frozen=True)
class Assessment:
    status: Status
    advisories: tuple[Advisory, ...] = ()


def assess_advisories(
    route: RouteSegment, feed: Feed | None, *, now: datetime
) -> Assessment:
    """Return possible warnings, never road-open status or route changes."""
    if now.utcoffset() is None:
        raise ValueError("now must be timezone aware")
    if (
        feed is None
        or feed.valid_until.utcoffset() is None
        or now >= feed.valid_until
        or not feed.advisories
    ):
        return Assessment("unknown")

    matches: list[Advisory] = []
    uncertain = False
    for event in feed.advisories:
        if event.segment_id and event.segment_id != route.segment_id:
            continue
        if event.direction not in (None, "both", route.direction):
            continue
        if event.vehicle not in (None, "all", route.vehicle):
            continue
        start, end = event.start, event.end
        if (
            start is None
            or end is None
            or start.utcoffset() is None
            or end.utcoffset() is None
            or end <= start
        ):
            uncertain = True
            continue
        if not start <= now < end:
            continue
        if not event.segment_id or event.direction is None or event.vehicle is None:
            uncertain = True
            continue
        matches.append(event)

    if matches:
        return Assessment("reported", tuple(matches))
    return Assessment("unknown" if uncertain else "no_applicable_report")
