"""Parser voor de NDW-configuratietabel measurement (DATEX II v2, MeasurementSiteTablePublication).

Per record staat ook welke `measuredValue index` in trafficspeed bij welke rijstrook hoort
(`measurementSpecificCharacteristics`). Alleen de snelheid voor alle voertuigen (`trafficSpeed`,
`anyVehicle`) telt; `lane1` is de linkerstrook, een spitsstrook (`hardShoulder`) komt er rechts naast.

In de live tabel is de naam van een record de betrouwbaarste bron voor weg, kilometer en rijbaan;
expliciete elementen (zoals `roadNumber`) winnen waar aanwezig. Afstandselementen (`offsetDistance`)
beschrijven AlertC-offsets, geen hectometrering, en worden genegeerd.

Records met een ander `measurementSiteLocation xsi:type` dan `Point` worden overgeslagen: dat zijn
(live ca. 75%) reistijdtrajecten waarvan de weergavecoördinaat aan het eind van het traject ligt.
"""

from __future__ import annotations

from typing import IO

from lxml import etree

from ..model import Carriageway, LocationTable, SiteLocation, parse_float, parse_site_name
from ._xml import XSI_TYPE, local, records, text

_TAGS = tuple(
    f"{{*}}{n}"
    for n in (
        "measurementSiteLocation",
        "measurementSiteName",
        "roadNumber",
        "roadName",
        "carriageway",
        "latitude",
        "longitude",
        "measurementSpecificCharacteristics",
        "specificLane",
        "specificMeasurementValueType",
        "vehicleType",
    )
)
_SLOTS = {"specificLane": 1, "specificMeasurementValueType": 2, "vehicleType": 3}


def _speed_lanes(characteristics: list[list]) -> tuple[tuple[int, int], ...]:
    """[index, strook, soort, voertuig] -> (index, strooknummer) voor de snelheid van alle voertuigen."""
    # Veel provinciale meetpunten geven per strook ook snelheden per lengteklasse (zonder vehicleType);
    # alleen de waarde voor alle voertuigen telt, één per strook.
    numbered: dict[int, int] = {}
    shoulder: int | None = None
    for index, lane, kind, vehicle in characteristics:
        if kind != "trafficSpeed" or vehicle != "anyVehicle":
            continue
        if lane.startswith("lane") and lane[4:].isdigit():
            if int(lane[4:]) not in numbered.values():
                numbered[index] = int(lane[4:])
        elif lane == "hardShoulder" and shoulder is None:
            shoulder = index
    if shoulder is not None and numbered:
        numbered[shoulder] = max(numbered.values()) + 1
    return tuple(sorted(numbered.items()))


def _record(record: etree._Element) -> tuple[str, SiteLocation] | None:
    site_id = record.get("id")
    if site_id is None:
        return None
    name = road = None
    side = Carriageway.UNKNOWN
    latitude = longitude = None
    characteristics: list[list] = []
    current: list | None = None
    for element in record.iter(*_TAGS):
        n = local(element)
        if n == "measurementSpecificCharacteristics":
            # Genest: alleen het buitenste element draagt de index.
            if (index := element.get("index")) is not None and index.isdigit():
                current = [int(index), "", "", ""]
                characteristics.append(current)
        elif n in _SLOTS:
            if current is not None:
                current[_SLOTS[n]] = text(element)
        elif n == "measurementSiteLocation":
            kind = element.get(XSI_TYPE)
            if kind is not None and kind.split(":")[-1] != "Point":
                return None
        elif n == "measurementSiteName":
            if name is None:
                for value in element.iter("{*}value"):
                    if t := text(value):
                        name = t
                        break
        elif n in ("roadNumber", "roadName"):
            if road is None and (t := text(element)):
                road = t.upper().replace(" ", "")
        elif n == "carriageway":
            lowered = text(element).lower()
            if "left" in lowered:
                side = Carriageway.LEFT
            elif "right" in lowered:
                side = Carriageway.RIGHT
        elif n in ("latitude", "longitude"):
            value = parse_float(text(element))
            if value is not None and n == "latitude":
                latitude = value
            elif value is not None:
                longitude = value
    from_name = parse_site_name(name) if name else None
    if side == Carriageway.UNKNOWN and from_name is not None:
        side = from_name.carriageway
    return site_id, SiteLocation(
        road=road or (from_name.road if from_name else None),
        carriageway=side,
        kilometer=from_name.kilometer if from_name else None,
        latitude=latitude,
        longitude=longitude,
        name=name,
        speed_lanes=_speed_lanes(characteristics),
    )


def parse_location_table(source: IO[bytes]) -> LocationTable:
    sites = dict(r for record in records(source, "measurementSiteRecord") if (r := _record(record)))
    return LocationTable(sites)
