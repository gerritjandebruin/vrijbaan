"""Plaatsnamen langs de weg uit de VILD: "A2 → Amsterdam, tussen afrit 6 Maarssen en afrit 5 Breukelen"."""

from __future__ import annotations

from collections.abc import Iterable
from dataclasses import dataclass
from enum import StrEnum
from pathlib import Path

from .model import Carriageway, parse_float, parse_int


class PlaceKind(StrEnum):
    JUNCTION = "JUNCTION"
    EXIT = "EXIT"
    CROSSING = "CROSSING"
    STRUCTURE = "STRUCTURE"


@dataclass(frozen=True)
class RoadPlace:
    """Een herkenbaar punt langs de weg; `segment` is het VILD-wegvak waar "richting ..." uit komt."""

    road: str
    kilometer: float
    kind: PlaceKind
    exit_number: str | None
    name: str
    segment: int

    @property
    def label(self) -> str:
        """Zoals het op de borden en in de verkeersinformatie heet."""
        if self.kind == PlaceKind.JUNCTION:
            return f"knp. {self.name}"
        if self.kind == PlaceKind.EXIT:
            return f"afrit {self.exit_number} {self.name}" if self.exit_number else f"afrit {self.name}"
        return self.name


@dataclass(frozen=True)
class RoadSegment:
    """Een wegvak met de namen van beide uiteinden; `km_increases_towards_to` None als onduidelijk."""

    id: int
    road: str
    from_name: str
    to_name: str
    km_increases_towards_to: bool | None


@dataclass(frozen=True)
class PlaceDescription:
    towards: str | None
    previous: RoadPlace | None
    next: RoadPlace | None


def places_label(previous: RoadPlace | None, next_: RoadPlace | None) -> str | None:
    if previous and next_:
        return f"tussen {previous.label} en {next_.label}"
    if previous:
        return f"na {previous.label}"
    if next_:
        return f"vóór {next_.label}"
    return None


class PlaceIndex:
    def __init__(self, places: Iterable[RoadPlace] = (), segments: Iterable[RoadSegment] = ()):
        self._by_road: dict[str, list[RoadPlace]] = {}
        for place in places:
            self._by_road.setdefault(place.road.upper(), []).append(place)
        for road_places in self._by_road.values():
            road_places.sort(key=lambda p: p.kilometer)
        self._segments = {s.id: s for s in segments}

    def __len__(self) -> int:
        return sum(len(p) for p in self._by_road.values())

    def nearest(self, road: str, kilometer: float, max_km: float = 2.0) -> RoadPlace | None:
        places = self._by_road.get(road.upper())
        if not places:
            return None
        place = min(places, key=lambda p: abs(p.kilometer - kilometer))
        return place if abs(place.kilometer - kilometer) <= max_km else None

    def describe(self, road: str, kilometer: float, carriageway: Carriageway) -> PlaceDescription:
        previous, next_ = self.between(road, kilometer, kilometer, carriageway)
        return PlaceDescription(self._towards(previous or next_, carriageway), previous, next_)

    def between(
        self, road: str, from_km: float, to_km: float, carriageway: Carriageway
    ) -> tuple[RoadPlace | None, RoadPlace | None]:
        """Het laatste punt vóór het begin en het eerste na het eind, in rijrichting."""
        places = self._by_road.get(road.upper(), [])
        low, high = min(from_km, to_km), max(from_km, to_km)
        below = next((p for p in reversed(places) if p.kilometer <= low), None)
        above = next((p for p in places if p.kilometer >= high and p != below), None)
        return (above, below) if carriageway == Carriageway.LEFT else (below, above)

    def _towards(self, place: RoadPlace | None, carriageway: Carriageway) -> str | None:
        if place is None or carriageway == Carriageway.UNKNOWN:
            return None
        segment = self._segments.get(place.segment)
        if segment is None or segment.km_increases_towards_to is None:
            return None
        driving_up = carriageway == Carriageway.RIGHT
        return segment.to_name if driving_up == segment.km_increases_towards_to else segment.from_name

    @classmethod
    def parse(cls, lines: Iterable[str]) -> PlaceIndex:
        """Leest het uittreksel: `P;weg;km;soort;afrit;naam;wegvak` en `S;id;weg;van;naar;1|-1|0`."""
        places, segments = [], []
        for raw in lines:
            line = raw.rstrip("\r\n")
            if not line.strip() or line.startswith("#"):
                continue
            f = line.split(";")
            if f[0] == "P" and len(f) >= 7:
                km = parse_float(f[2])
                if km is None or f[3] not in PlaceKind.__members__:
                    continue
                places.append(RoadPlace(f[1], km, PlaceKind(f[3]), f[4] or None, f[5], parse_int(f[6]) or 0))
            elif f[0] == "S" and len(f) >= 6:
                segment_id = parse_int(f[1])
                if segment_id is None:
                    continue
                direction = {"1": True, "-1": False}.get(f[5])
                segments.append(RoadSegment(segment_id, f[2], f[3], f[4], direction))
        return cls(places, segments)

    @classmethod
    def load(cls, path: Path) -> PlaceIndex:
        with path.open(encoding="utf-8") as fh:
            return cls.parse(fh)
