"""Parser voor de NDW-feed `actueel_beeld` (DATEX II 3, SituationPublication).

Eén record per maatregel of gebeurtenis: ongevallen, pechgevallen, voorwerpen op de weg, afsluitingen en
snelheidsbeperkingen bij werk in uitvoering, spitsstroken. Elk record heeft coördinaten: een punt met
rijrichting (`pointByCoordinates`) of een lijn in rijrichting (`gmlLineString`). Daarmee koppelt
[vrijbaan.incidents] het record aan weg, rijbaan en kilometer, met dezelfde wegkoppeling als de GPS.

Alleen de `locationReference` van het record telt; een omleidingsroute (`alternativeRoute`) niet.
"""

from __future__ import annotations

import re
from dataclasses import dataclass
from datetime import datetime
from typing import IO

from lxml import etree

from ._xml import XSI_TYPE, local, records, text

#: Velden waarin het soort gebeurtenis staat; per recordtype heet het anders.
_DETAIL_FIELDS = frozenset(
    {
        "accidentType",
        "vehicleObstructionType",
        "obstructionType",
        "roadOrCarriagewayOrLaneManagementType",
        "generalNetworkManagementType",
        "abnormalTrafficType",
        "speedManagementType",
        "reroutingManagementType",
        "roadMaintenanceType",
    }
)
_FRACTION = re.compile(r"(\.\d{6})\d+")


@dataclass(frozen=True)
class Situation:
    record_id: str
    #: Het DATEX-recordtype zonder prefix: Accident, VehicleObstruction, MaintenanceWorks, ...
    record_type: str
    #: Bijv. brokenDownVehicle of laneClosures; None als het record het niet zegt.
    detail: str | None
    #: `causeType`, bijv. roadMaintenance.
    cause: str | None
    #: Geldigheid als epoch-seconden; None = open.
    start: float | None
    end: float | None
    #: (lat, lon); één punt, of een lijn in rijrichting.
    points: tuple[tuple[float, float], ...]
    bearing: float | None
    #: Op de hoofdrijbaan (niet op een toe- of afrit of parallelbaan).
    main_carriageway: bool
    #: Externe code van de locatie, bij bruggen de RIS-index (bijv. NLBVG002340560300560).
    location_code: str | None = None

    def valid_at(self, moment: float) -> bool:
        return (self.start is None or self.start <= moment) and (self.end is None or moment <= self.end)


def _epoch(value: str) -> float | None:
    try:
        return datetime.fromisoformat(_FRACTION.sub(r"\1", value.replace("Z", "+00:00"))).timestamp()
    except ValueError:
        return None


def _float(value: str) -> float | None:
    try:
        return float(value)
    except ValueError:
        return None


def _location(
    reference: etree._Element,
) -> tuple[tuple[tuple[float, float], ...], float | None, bool, str | None]:
    points: list[tuple[float, float]] = []
    lat = lon = bearing = None
    carriageway = code = None
    for element in reference.iter():
        name = local(element)
        if name == "posList" and not points:
            values = [float(v) for v in text(element).split()]
            points = list(zip(values[0::2], values[1::2], strict=False))
        elif name == "latitude" and lat is None:
            lat = _float(text(element))
        elif name == "longitude" and lon is None:
            lon = _float(text(element))
        elif name == "bearing" and bearing is None:
            bearing = _float(text(element))
        elif name == "carriageway" and carriageway is None and len(element) == 0:
            carriageway = text(element)
        elif name == "externalLocationCode" and code is None:
            code = text(element) or None
    if not points and lat is not None and lon is not None:
        points = [(lat, lon)]
    return tuple(points), bearing, carriageway in (None, "mainCarriageway"), code


def _record(record: etree._Element) -> Situation | None:
    detail = cause = None
    start = end = None
    location: tuple[tuple[tuple[float, float], ...], float | None, bool, str | None] = ((), None, True, None)
    for child in record:
        name = local(child)
        if name == "locationReference":
            location = _location(child)
        elif name == "validity":
            for element in child.iter():
                n = local(element)
                if n == "overallStartTime":
                    start = _epoch(text(element))
                elif n == "overallEndTime":
                    end = _epoch(text(element))
        elif name == "cause":
            for element in child.iter():
                if local(element) == "causeType":
                    cause = text(element)
        elif name in _DETAIL_FIELDS and detail is None:
            detail = text(child)
    points, bearing, main, code = location
    if not points:
        return None
    return Situation(
        record_id=record.get("id") or "",
        record_type=(record.get(XSI_TYPE) or "").rpartition(":")[2],
        detail=detail,
        cause=cause,
        start=start,
        end=end,
        points=points,
        bearing=bearing,
        main_carriageway=main,
        location_code=code,
    )


def parse_situations(source: IO[bytes]) -> list[Situation]:
    result = []
    for element in records(source, "situationRecord"):
        situation = _record(element)
        if situation is not None:
            result.append(situation)
    return result
