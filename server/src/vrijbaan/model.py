"""Domeinmodel: matrixborden, meetpunten en hun locaties.

Rechtstreeks overgezet uit de Kotlin-module `core` (nl.vrijbaan.core.model);
de afwegingen staan daar en in de README uitgebreider beschreven.
"""

from __future__ import annotations

import math
import re
from dataclasses import dataclass, field
from enum import StrEnum
from functools import cached_property

_FLOAT = re.compile(r"[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?")
_INT = re.compile(r"[+-]?\d+")


def parse_float(text: str | None) -> float | None:
    """Als Kotlins `toDoubleOrNull`: alleen gewone decimale getallen, geen nan/inf/underscores."""
    if text is None:
        return None
    text = text.strip()
    if not _FLOAT.fullmatch(text):
        return None
    value = float(text)
    return value if math.isfinite(value) else None


def parse_int(text: str | None) -> int | None:
    if text is None:
        return None
    text = text.strip()
    return int(text) if _INT.fullmatch(text) else None


class Carriageway(StrEnum):
    """Rijbaan (kant van de weg). Rechts: hectometrering oplopend; links: aflopend."""

    RIGHT = "R"
    LEFT = "L"
    UNKNOWN = "?"


class SignalAspect(StrEnum):
    """Wat een matrixbord boven een rijstrook toont. De volgorde is die van restrictiviteit."""

    RED_CROSS = "red_cross"
    MERGE_LEFT = "merge_left"
    MERGE_RIGHT = "merge_right"
    CLOSED_AHEAD = "closed_ahead"
    SPEED_LIMIT = "speed_limit"
    LANE_OPEN = "lane_open"
    END_OF_RESTRICTIONS = "end_of_restrictions"
    BLANK = "blank"
    UNKNOWN = "unknown"

    @classmethod
    def from_pictogram_description(cls, description: str) -> SignalAspect:
        """Herleidt een displaywaarde (bijv. `lane_closed`, `merge_left`, `speedlimit`)."""
        d = description.lower().replace("_", "").replace(" ", "")
        if "mergeleft" in d:
            return cls.MERGE_LEFT
        if "mergeright" in d:
            return cls.MERGE_RIGHT
        if "laneclosedahead" in d:
            return cls.CLOSED_AHEAD
        if "laneclosed" in d or "roadclosed" in d:
            return cls.RED_CROSS
        if "laneopen" in d:
            return cls.LANE_OPEN
        if "endofrestriction" in d or "restrictionend" in d:
            return cls.END_OF_RESTRICTIONS
        if "speed" in d:
            return cls.SPEED_LIMIT
        if "blank" in d or not d:
            return cls.BLANK
        return cls.UNKNOWN


CLOSURE_ASPECTS = frozenset(
    {SignalAspect.RED_CROSS, SignalAspect.MERGE_LEFT, SignalAspect.MERGE_RIGHT, SignalAspect.CLOSED_AHEAD}
)

_SIGNAL_ROAD = re.compile(r"\b([ANan]\d{1,3})\b")
_SIGNAL_KM = re.compile(r"\b(\d{1,3}[.,]\d{1,3})\b")
_SIGNAL_LANE = re.compile(r"(?i)(?:lane|strook|rijstrook)[ _-]?(\d{1,2})")


@dataclass(frozen=True)
class SignalLocation:
    """Locatie van een bord; elk veld optioneel."""

    road: str | None = None
    kilometer: float | None = None
    lane: int | None = None
    carriageway: Carriageway = Carriageway.UNKNOWN

    @classmethod
    def parse(cls, unit_id: str) -> SignalLocation:
        """Best effort uit een unit-id (de oudere DATEX II-vorm gaf geen losse locatie)."""
        road = _SIGNAL_ROAD.search(unit_id)
        km = _SIGNAL_KM.search(unit_id)
        lane = _SIGNAL_LANE.search(unit_id)
        return cls(
            road=road.group(1).upper() if road else None,
            kilometer=parse_float(km.group(1).replace(",", ".")) if km else None,
            lane=parse_int(lane.group(1)) if lane else None,
        )


@dataclass(frozen=True)
class MatrixSignal:
    """Eén matrixbord uit de feed Matrixsignaalinformatie."""

    unit_id: str
    aspect: SignalAspect
    speed_limit_kmh: int | None = None
    raw_descriptions: tuple[str, ...] = ()
    publication_time: str | None = None
    location: SignalLocation | None = None


@dataclass(frozen=True)
class ClosedLane:
    """Een strook die volgens de borden dicht is (rood kruis) of verderop dichtgaat (pijl)."""

    signal: MatrixSignal
    location: SignalLocation

    @property
    def is_hard_closure(self) -> bool:
        return self.signal.aspect == SignalAspect.RED_CROSS


def detect_closures(signals: list[MatrixSignal], road_filter: str | None = None) -> list[ClosedLane]:
    """Filtert de borden tot afsluitingen, optioneel op één weg; gesorteerd op weg, km, strook."""
    road = road_filter.strip().upper() if road_filter else None
    closures = [
        ClosedLane(s, s.location or SignalLocation.parse(s.unit_id))
        for s in signals
        if s.aspect in CLOSURE_ASPECTS
    ]
    closures = [c for c in closures if road is None or (c.location.road or "").upper() == road]
    return sorted(
        closures,
        key=lambda c: (
            c.location.road or "￿",
            c.location.kilometer if c.location.kilometer is not None else math.inf,
            c.location.lane if c.location.lane is not None else math.inf,
        ),
    )


_MONIBAS = re.compile(r"(\d{4})(hr[lr]|[a-z]{3})(\d{4})")


@dataclass(frozen=True)
class MeasurementLocation:
    """Weg, kilometer en rijbaan van een meetpunt."""

    road: str
    kilometer: float
    carriageway: Carriageway

    @classmethod
    def parse(cls, site_id: str) -> MeasurementLocation | None:
        """MONIBAS-heuristiek: `RWS01_MONIBAS_0021hrl0088ra` → A2, links, km 8,8."""
        match = _MONIBAS.search(site_id)
        if match is None:
            return None
        road_digits, code, hectometer = match.groups()
        road_number = int(road_digits[:3])
        if road_number <= 0:
            return None
        side = {"hrr": Carriageway.RIGHT, "hrl": Carriageway.LEFT}.get(code, Carriageway.UNKNOWN)
        return cls(f"A{road_number}", int(hectometer) / 10.0, side)


@dataclass(frozen=True)
class SpeedMeasurement:
    """Eén meetlocatie uit trafficspeed: gewogen gemiddelde snelheid en intensiteit.

    `speeds_by_index` is de snelheid per `measuredValue index`, alleen waar voertuigen gemeten zijn.
    Welke rijstrook bij welke index hoort, staat in de configuratietabel (`SiteLocation.speed_lanes`).
    """

    site_id: str
    average_speed_kmh: float | None
    flow_vehicles_per_hour: int | None = None
    measurement_time: str | None = None
    speeds_by_index: tuple[tuple[int, float], ...] = ()

    def lane_speeds(self, site: SiteLocation | None) -> tuple[tuple[int, float], ...]:
        """Snelheid per rijstrook (1 = linkerstrook), op strooknummer; leeg zonder tabel."""
        if site is None or not site.speed_lanes or not self.speeds_by_index:
            return ()
        lanes = dict(site.speed_lanes)
        return tuple(sorted((lanes[i], v) for i, v in self.speeds_by_index if i in lanes))


@dataclass(frozen=True)
class SiteLocation:
    """Locatie van een meetlocatie uit de configuratietabel; alle velden optioneel."""

    road: str | None = None
    carriageway: Carriageway = Carriageway.UNKNOWN
    kilometer: float | None = None
    latitude: float | None = None
    longitude: float | None = None
    name: str | None = None
    # measuredValue-index -> rijstrook (1 = linkerstrook), voor de snelheid van alle voertuigen.
    speed_lanes: tuple[tuple[int, int], ...] = ()


_NAME_CODE = re.compile(r"^(\d{3})(hrr|hrl|[a-z]{3})(\d{6})$", re.IGNORECASE)
_NAME_ROAD = re.compile(r"\b([AN])\s?(\d{1,3})\b", re.IGNORECASE)
_NAME_KM = re.compile(r"(?:km|hmp)\.?\s*(\d{1,4}(?:[.,]\d{1,3})?)", re.IGNORECASE)
# Kale kilometer kort na het wegnummer ("N446 4.8 tm ..."); een decimaal getal binnen twaalf
# niet-cijfertekens, zodat een kruisend wegnummer niet als kilometrering wordt gelezen.
_NAME_KM_AFTER_ROAD = re.compile(r"\b[AN]\s?\d{1,3}\b\D{0,12}?(\d{1,3}[.,]\d{1,3})", re.IGNORECASE)
# Re/Li mag aan een getal vastzitten ("18.8Li") maar niet middenin een woord.
_NAME_RIGHT = re.compile(r"(?<![A-Za-z])(Re|Rechts)(?![A-Za-z])", re.IGNORECASE)
_NAME_LEFT = re.compile(r"(?<![A-Za-z])(Li|Links)(?![A-Za-z])", re.IGNORECASE)


def parse_site_name(name: str) -> SiteLocation:
    """Weg, kilometer en rijbaan uit de naam van een meetlocatie.

    Waargenomen vormen: "N470 km 15.391 Re", "N 207 hmp 33.5 Re", "058hrr074898" (MONIBAS-code,
    km in meters) en "N11 18.8Li tot N11 18.4Li". Straatnamen leveren niets op.
    """
    code = _NAME_CODE.match(name.strip())
    if code:
        road_digits, side, hectometer = code.groups()
        road_number = int(road_digits)
        if road_number > 0:
            return SiteLocation(
                road=f"A{road_number}",
                kilometer=int(hectometer) / 1000.0,
                carriageway={"hrr": Carriageway.RIGHT, "hrl": Carriageway.LEFT}.get(
                    side.lower(), Carriageway.UNKNOWN
                ),
                name=name,
            )

    road_match = _NAME_ROAD.search(name)
    km_match = _NAME_KM.search(name) or _NAME_KM_AFTER_ROAD.search(name)
    if _NAME_RIGHT.search(name):
        side = Carriageway.RIGHT
    elif _NAME_LEFT.search(name):
        side = Carriageway.LEFT
    else:
        side = Carriageway.UNKNOWN
    return SiteLocation(
        road=road_match.group(1).upper() + road_match.group(2) if road_match else None,
        kilometer=parse_float(km_match.group(1).replace(",", ".")) if km_match else None,
        carriageway=side,
        name=name,
    )


@dataclass(frozen=True)
class PositionedSite:
    """Een meetlocatie met volledig bekende plek."""

    site_id: str
    road: str
    carriageway: Carriageway
    kilometer: float
    latitude: float
    longitude: float


@dataclass
class LocationTable:
    """Meetlocatie-id → locatie. De tabel wint per veld, de MONIBAS-heuristiek vult gaten."""

    by_site_id: dict[str, SiteLocation] = field(default_factory=dict)

    def __len__(self) -> int:
        return len(self.by_site_id)

    def get(self, site_id: str) -> SiteLocation | None:
        return self.by_site_id.get(site_id)

    def resolve(self, site_id: str) -> MeasurementLocation | None:
        entry = self.by_site_id.get(site_id)
        fallback = MeasurementLocation.parse(site_id)
        if entry is None:
            return fallback
        road = entry.road or (fallback.road if fallback else None)
        if road is None:
            return fallback
        kilometer = (
            entry.kilometer if entry.kilometer is not None else (fallback.kilometer if fallback else None)
        )
        if kilometer is None:
            return fallback
        side = entry.carriageway
        if side == Carriageway.UNKNOWN:
            side = fallback.carriageway if fallback else Carriageway.UNKNOWN
        return MeasurementLocation(road, kilometer, side)

    @cached_property
    def positioned(self) -> list[PositionedSite]:
        """Alle meetlocaties met coördinaten, weg en kilometer: de referentie voor GPS-koppeling."""
        result = []
        for site_id, site in self.by_site_id.items():
            if site.latitude is None or site.longitude is None:
                continue
            location = self.resolve(site_id)
            if location is None:
                continue
            result.append(
                PositionedSite(
                    site_id,
                    location.road,
                    location.carriageway,
                    location.kilometer,
                    site.latitude,
                    site.longitude,
                )
            )
        return result

    def coordinates(self, site_id: str) -> tuple[float, float] | None:
        entry = self.by_site_id.get(site_id)
        if entry is None or entry.latitude is None or entry.longitude is None:
            return None
        return entry.latitude, entry.longitude
