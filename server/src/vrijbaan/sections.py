"""Trajectcontroles: welke liggen er vóór je, en zit je er al in.

De lijst (trajectcontroles.csv) is met de hand bijgehouden: NDW publiceert geen open dataset met
trajectcontroles, het OM alleen een lijst met namen. Of een controle op dit moment meet, is niet bekend.
"""

from __future__ import annotations

from dataclasses import dataclass
from importlib import resources

from .model import Carriageway
from .position import RoadPosition


@dataclass(frozen=True)
class SectionControl:
    road: str
    carriageway: Carriageway | None  # None = beide richtingen
    from_km: float
    to_km: float
    name: str


@dataclass(frozen=True)
class SectionAhead:
    """Een trajectcontrole op jouw weg en rijbaan, gezien vanaf je positie."""

    control: SectionControl
    distance_km: float  # tot het begin; 0 als je er al in zit
    until_distance_km: float  # tot het eind

    @property
    def is_here(self) -> bool:
        return self.distance_km <= 0.0

    @property
    def length_km(self) -> float:
        return self.control.to_km - self.control.from_km


def parse_sections(text: str) -> list[SectionControl]:
    sections = []
    for line in text.splitlines():
        line = line.strip()
        if not line or line.startswith("#") or line.startswith("weg;"):
            continue
        road, side, from_km, to_km, name = line.split(";", 4)
        lo, hi = sorted((float(from_km), float(to_km)))
        carriageway = None if side == "*" else Carriageway(side)
        sections.append(SectionControl(road.upper(), carriageway, lo, hi, name))
    return sections


def load_sections() -> list[SectionControl]:
    return parse_sections(resources.files("vrijbaan").joinpath("trajectcontroles.csv").read_text("utf-8"))


def sections_ahead(
    sections: list[SectionControl], position: RoadPosition, lookahead_km: float
) -> list[SectionAhead]:
    """Trajectcontroles op je eigen weg en rijbaan waar je in zit of die binnen `lookahead_km` beginnen."""
    if position.carriageway == Carriageway.UNKNOWN:
        return []
    result = []
    for section in sections:
        if section.road != position.road.upper():
            continue
        if section.carriageway is not None and section.carriageway != position.carriageway:
            continue
        if position.carriageway == Carriageway.RIGHT:
            start, end = section.from_km - position.kilometer, section.to_km - position.kilometer
        else:
            start, end = position.kilometer - section.to_km, position.kilometer - section.from_km
        if end < 0.0 or start > lookahead_km:
            continue
        result.append(SectionAhead(section, max(start, 0.0), end))
    return sorted(result, key=lambda s: s.distance_km)
