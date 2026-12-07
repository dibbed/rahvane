"""Opt-in acceptance cases against the local, pinned Gorgan OSM place index."""

import os

import pytest

from rahvane.places import PlaceIndex, normalize_name

CASES = (
    ("city", "گرگان", "گرگان"),
    ("persian-keyboard", "شاليكوبي", "شالیکوبی"),
    ("latin-alias", "Alangdareh Forest", "جنگل النگدره"),
    ("half-space", "جنگل النگ‌دره", "جنگل النگدره"),
    ("persian-numeral", "رازی ۱", "رازی ۱"),
    ("arabic-numeral", "رازي ١", "رازی ۱"),
    ("ascii-numeral", "رازی 1", "رازی ۱"),
    ("street-name", "بلوار ناهارخوران", "بلوار ناهارخوران"),
)


@pytest.fixture(scope="module")
def gorgan_index():
    path = os.environ.get("RAHVANE_GORGAN_PLACES")
    if not path:
        pytest.skip("Set RAHVANE_GORGAN_PLACES to the locally built pinned OSM index")
    return PlaceIndex.load(path)


@pytest.mark.parametrize(("case", "query", "expected"), CASES, ids=[c[0] for c in CASES])
def test_known_public_place_in_first_three(gorgan_index, case, query, expected):
    places = gorgan_index.search(query, limit=3)
    assert normalize_name(expected) in {normalize_name(p.name) for p in places}, case


def test_numbered_road_never_matches_another_number(gorgan_index):
    places = gorgan_index.search("رازی ۱", limit=20)
    assert places
    assert all("16/1" not in normalize_name(place.name) for place in places)
    assert any(normalize_name(place.name) == "رازی 16/1"
               for place in gorgan_index.search("رازی ۱۶/۱", limit=3))


def test_ambiguous_street_name_retains_multiple_locations(gorgan_index):
    places = gorgan_index.search("ولیعصر", limit=3)
    assert len({(p.point.lat, p.point.lon) for p in places}) > 1


def test_unknown_query_does_not_invent_places(gorgan_index):
    assert not gorgan_index.search("نام ساختگی آبی ۹۸۷۶۵۴۳۲۱")
