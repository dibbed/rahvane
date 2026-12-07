from dataclasses import replace
from datetime import UTC, datetime, timedelta

import pytest

from rahvane.road_advisories import Advisory, Feed, RouteSegment, assess_advisories

NOW = datetime(2026, 12, 7, 9, tzinfo=UTC)
ROUTE = RouteSegment(segment_id="synthetic-gorgan-01", direction="eastbound", vehicle="car")
CLOSURE = Advisory(
    kind="closure",
    segment_id=ROUTE.segment_id,
    direction="eastbound",
    vehicle="all",
    start=NOW - timedelta(minutes=5),
    end=NOW + timedelta(minutes=5),
)
FRESH = Feed(valid_until=NOW + timedelta(minutes=5), advisories=(CLOSURE,))


def test_active_warning_matches_segment_direction_and_vehicle():
    result = assess_advisories(ROUTE, FRESH, now=NOW)
    assert result.status == "reported"
    assert result.advisories == (CLOSURE,)


@pytest.mark.parametrize(
    "change",
    [
        {"end": NOW},
        {"direction": "westbound"},
        {"vehicle": "truck"},
        {"segment_id": "unrelated-synthetic-segment"},
    ],
)
def test_inapplicable_notices_do_not_show_a_warning(change):
    event = replace(CLOSURE, **change)
    result = assess_advisories(ROUTE, replace(FRESH, advisories=(event,)), now=NOW)
    assert result.status == "no_applicable_report"
    assert not result.advisories


@pytest.mark.parametrize("feed", [None, replace(FRESH, valid_until=NOW)])
def test_unavailable_or_stale_feed_never_claims_an_open_road(feed):
    assert assess_advisories(ROUTE, feed, now=NOW).status == "unknown"


@pytest.mark.parametrize("change", [{"segment_id": None}, {"end": None}])
def test_unlocated_or_unbounded_notice_never_becomes_a_specific_warning(change):
    event = replace(CLOSURE, **change)
    result = assess_advisories(ROUTE, replace(FRESH, advisories=(event,)), now=NOW)
    assert result.status == "unknown"
    assert not result.advisories


def test_fresh_but_empty_feed_cannot_establish_road_status():
    assert assess_advisories(ROUTE, replace(FRESH, advisories=()), now=NOW).status == "unknown"


@pytest.mark.parametrize("kind", ["restriction", "roadworks"])
def test_warnings_do_not_conflate_restrictions_and_roadworks_with_closures(kind):
    event = replace(CLOSURE, kind=kind)
    result = assess_advisories(ROUTE, replace(FRESH, advisories=(event,)), now=NOW)
    assert result.status == "reported"
    assert result.advisories[0].kind == kind
