"""Parser voor de NDW-configuratietabel measurement (DATEX II v2, MeasurementSiteTablePublication).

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
    )
)


def _record(record: etree._Element) -> tuple[str, SiteLocation] | None:
    site_id = record.get("id")
    if site_id is None:
        return None
    name = road = None
    side = Carriageway.UNKNOWN
    latitude = longitude = None
    for element in record.iter(*_TAGS):
        n = local(element)
        if n == "measurementSiteLocation":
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
    )


def parse_location_table(source: IO[bytes]) -> LocationTable:
    sites = dict(r for record in records(source, "measurementSiteRecord") if (r := _record(record)))
    return LocationTable(sites)
