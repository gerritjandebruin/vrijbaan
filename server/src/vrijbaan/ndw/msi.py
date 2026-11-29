"""Parser voor de NDW-feed Matrixsignaalinformatie.

De live feed is geen DATEX II maar een eigen NDW-formaat (`NdwVms`): `event`-elementen met
`sign_id`, `lanelocation` (road/carriageway/lane/km) en `display`, waarvan het kindelement de
bordstand is. Elk bord staat erin als twee events met dezelfde `sign_id`: één met alleen de locatie
(vaak maanden oud) en één met alleen de display. Die worden samengevoegd; meerdere displays voor
hetzelfde bord: laatste wint.

Rijbaan `R`/`L` is de hoofdrijbaan; kleine letters (verbindingswegen, parallelbanen) blijven onbekend.
De oudere DATEX II-vorm (`vmsUnit`/`pictogramDescription`) wordt nog herkend.
"""

from __future__ import annotations

import re
from dataclasses import replace
from typing import IO

from lxml import etree

from ..model import Carriageway, MatrixSignal, SignalAspect, SignalLocation, parse_float
from ._xml import local, records, text

_EVENT_FIELDS = frozenset({"sign_id", "ts_state", "road", "carriageway", "lane", "km"})
_ASPECT_ORDER = list(SignalAspect)


def _carriageway(value: str) -> Carriageway:
    if value == "R" or value.lower() == "right":
        return Carriageway.RIGHT
    if value == "L" or value.lower() == "left":
        return Carriageway.LEFT
    return Carriageway.UNKNOWN


def _event(event: etree._Element) -> tuple[str | None, SignalLocation | None, MatrixSignal | None]:
    # Een event is klein en plat: velden staan direct onder <event> of onder <lanelocation>, de
    # bordstand onder <display>. Eén keer langs de kinderen is veel sneller dan zoeken.
    fields: dict[str, str] = {}
    shown: list[etree._Element] = []
    has_location = False
    for child in event:
        n = local(child)
        if n == "display":
            shown = [e for e in child.iterdescendants() if local(e)]
        elif n == "lanelocation":
            has_location = True
            for field in child:
                if (f := local(field)) in _EVENT_FIELDS:
                    fields[f] = text(field)
        elif n in _EVENT_FIELDS:
            fields[n] = text(child)
    sign_id = fields.get("sign_id") or None
    location = None
    if has_location:
        lane = re.search(r"\d+", fields.get("lane", ""))
        location = SignalLocation(
            road=fields.get("road") or None,
            kilometer=parse_float(fields.get("km", "").replace(",", ".")),
            lane=int(lane.group()) if lane else None,
            carriageway=_carriageway(fields.get("carriageway", "")),
        )
    signal = None
    # Het laatste kindelement ván <display> ís de displaywaarde; speedlimit heeft de snelheid als tekst.
    if sign_id is not None and shown:
        name = local(shown[-1])
        speed = parse_float(text(shown[-1]))
        signal = MatrixSignal(
            unit_id=sign_id,
            aspect=SignalAspect.from_pictogram_description(name),
            speed_limit_kmh=int(speed) if speed is not None else None,
            raw_descriptions=(name,),
            publication_time=fields.get("ts_state") or None,
            location=location,
        )
    return sign_id, location, signal


def _vms_unit(unit: etree._Element, publication_time: str | None) -> MatrixSignal | None:
    unit_id = None
    descriptions: list[str] = []
    speed: int | None = None
    for element in unit.iter():
        n = local(element)
        if n is None:
            continue
        if n == "vmsUnitReference":
            unit_id = element.get("id") or unit_id
        elif n == "pictogramDescription":
            if t := text(element):
                descriptions.append(t)
        elif "speed" in n.lower() and (value := parse_float(text(element))) is not None:
            speed = int(value)
    if unit_id is None:
        return None
    return MatrixSignal(
        unit_id=unit_id,
        aspect=_dominant_aspect(descriptions),
        speed_limit_kmh=speed,
        raw_descriptions=tuple(descriptions),
        publication_time=publication_time,
    )


def _dominant_aspect(descriptions: list[str]) -> SignalAspect:
    """Eén DATEX II-bord kan meerdere pictogrammen melden; de meest restrictieve wint."""
    if not descriptions:
        return SignalAspect.BLANK
    aspects = {SignalAspect.from_pictogram_description(d) for d in descriptions}
    return next(a for a in _ASPECT_ORDER if a in aspects)


def parse_matrix_signals(source: IO[bytes]) -> list[MatrixSignal]:
    datex: list[MatrixSignal] = []
    by_sign: dict[str, MatrixSignal] = {}
    locations: dict[str, SignalLocation] = {}
    publication_time: str | None = None
    for element in records(source, "event", "vmsUnit", "publicationTime"):
        n = local(element)
        if n == "publicationTime":
            publication_time = text(element) or publication_time
        elif n == "vmsUnit":
            if (signal := _vms_unit(element, publication_time)) is not None:
                datex.append(signal)
        else:
            sign_id, location, signal = _event(element)
            if sign_id is not None and location is not None:
                locations[sign_id] = location
            if signal is not None:
                by_sign[signal.unit_id] = signal
    merged = [
        s
        if s.location is not None or s.unit_id not in locations
        else replace(s, location=locations[s.unit_id])
        for s in by_sign.values()
    ]
    return datex + merged
