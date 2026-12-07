import json
import re
import unicodedata
from pathlib import Path
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, TypeAdapter, field_validator

from rahvane.routing import Point, distance_m

MAX_PLACES = 50_000
MAX_INDEX_BYTES = 16_000_000
NUMBER_TOKEN = re.compile(r"\b\d+(?:/\d+)*\b")
NUMBER_SEPARATOR = re.compile(r"(?<=\d)\s*/\s*(?=\d)")
TRANSLATION = str.maketrans(
    "يىك٠١٢٣٤٥٦٧٨٩۰۱۲۳۴۵۶۷۸۹\u200c\u200d",
    "ییک01234567890123456789  ",
)


def normalize_name(value: str) -> str:
    value = unicodedata.normalize("NFKC", value).translate(TRANSLATION).casefold()
    value = NUMBER_SEPARATOR.sub("/", value)
    return " ".join(
        "".join(c for c in value if unicodedata.category(c) != "Mn" and c != "ـ").split()
    )


class Place(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True)
    name: str = Field(min_length=1, max_length=200)
    aliases: tuple[str, ...] = Field(default=(), max_length=8)
    point: Point
    kind: Literal["point", "road", "address"] = "point"

    @field_validator("name")
    @classmethod
    def valid_name(cls, value: str) -> str:
        if not normalize_name(value):
            raise ValueError("Empty name")
        return value

    @field_validator("aliases")
    @classmethod
    def valid_aliases(cls, values: tuple[str, ...]) -> tuple[str, ...]:
        if any(len(v) > 200 or not normalize_name(v) for v in values):
            raise ValueError("Invalid alias")
        return values


class PlaceQuery(BaseModel):
    model_config = ConfigDict(extra="forbid")
    query: str = Field(min_length=2, max_length=120, strict=True)
    limit: int = Field(default=8, ge=1, le=20, strict=True)
    near: Point | None = None

    @field_validator("query")
    @classmethod
    def valid_query(cls, value: str) -> str:
        if len(normalize_name(value)) < 2:
            raise ValueError("Query is too short")
        return value


class PlaceResult(BaseModel):
    source: Literal["openstreetmap"] = "openstreetmap"
    places: list[Place]


class PlaceIndex:
    def __init__(self, rows: list):
        if not 1 <= len(rows) <= MAX_PLACES:
            raise ValueError("Unsupported index size")
        places = TypeAdapter(list[Place]).validate_python(rows)
        self.entries = tuple(
            (place, tuple(dict.fromkeys(normalize_name(n) for n in (place.name, *place.aliases))))
            for place in places
        )

        snapshot = PlaceResult(places=places).model_dump_json().encode("utf-8")
        self.snapshot = snapshot if len(snapshot) <= MAX_INDEX_BYTES else None

    @classmethod
    def load(cls, path: str) -> "PlaceIndex":
        with Path(path).open("rb") as file:
            body = file.read(MAX_INDEX_BYTES + 1)
        if len(body) > MAX_INDEX_BYTES:
            raise ValueError("Place index is too large")
        rows = json.loads(body)
        if not isinstance(rows, list):
            raise TypeError("Expected a place array")
        return cls(rows)

    def search(self, query: str, limit: int = 8, *, near: Point | dict | None = None) -> list[Place]:
        request = PlaceQuery(query=query, limit=limit, near=near)
        query = normalize_name(request.query)
        tokens = query.split()
        numbers = set(NUMBER_TOKEN.findall(query))
        candidates = []
        for i, (place, names) in enumerate(self.entries):
            matches = []
            for name in names:
                if name == query:
                    matches.append(0)
                # Addresses require exact aliases; numbered places cannot share partial numbers.
                elif place.kind == "address" or (
                    numbers and not numbers.issubset(NUMBER_TOKEN.findall(name))
                ):
                    continue
                elif name.startswith(query) and not (
                    query[-1].isdecimal() and name[len(query) : len(query) + 1].isdecimal()
                ):
                    matches.append(1)
                elif all(token in name for token in tokens):
                    matches.append(2)
            if matches:
                distance = (
                    distance_m((request.near.lon, request.near.lat), (place.point.lon, place.point.lat))
                    if request.near is not None else 0.0
                )
                candidates.append((min(matches), distance, len(names[0]), names[0], i, place))
        candidates.sort(key=lambda row: row[:-1])
        return [row[-1] for row in candidates[:limit]]
