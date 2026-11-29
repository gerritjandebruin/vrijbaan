"""VILD (Verkeersinformatie Locatie Database): dBASE-tabel inlezen en het plaatsnamen-uittreksel maken.

Kalibratie op VILD 6.14.A (2026-09):

- de hectometrering staat in vier velden (HSTART/HEND, POS/NEG), in hectometers; het punt krijgt het
  gemiddelde van de ingevulde waarden (-1 = leeg);
- punten met een HECTO_CHAR (bijv. `f`) liggen op een verbindingsweg met eigen hectometrering;
- een wegvak heet "van → naar" in de positieve AlertC-richting; of de hectometrering die kant op
  oploopt, volgt uit de punten (POS_OFF wijst naar het volgende punt in positieve richting);
- buitenlandse punten vallen af via de gebiedsketen AREA_REF tot het land.
"""

from __future__ import annotations

import struct
from dataclasses import dataclass
from typing import IO, TextIO

from ..model import parse_float, parse_int
from ..places import PlaceKind, RoadPlace, RoadSegment

_KINDS = {
    "P1.1": PlaceKind.JUNCTION,  # knooppunt
    "P1.2": PlaceKind.JUNCTION,  # knooppunt (triangle)
    "P1.3": PlaceKind.EXIT,  # afrit
    "P1.12": PlaceKind.EXIT,  # aansluiting
    "P1.9": PlaceKind.CROSSING,  # verkeersplein
    "P1.11": PlaceKind.CROSSING,  # kruising
    "P3.1": PlaceKind.STRUCTURE,  # tunnel
    "P3.2": PlaceKind.STRUCTURE,  # brug
    "P3.40": PlaceKind.STRUCTURE,  # aquaduct
}


def read_dbf(source: IO[bytes], encoding: str = "cp1252") -> list[dict[str, str]]:
    """Minimale dBASE-lezer: veldnamen en tekstwaarden; verwijderde records (`*`) vallen af."""
    header = source.read(32)
    record_count, header_length, record_length = struct.unpack("<IHH", header[4:12])
    fields: list[tuple[str, int]] = []
    consumed = 32
    while True:
        first = source.read(1)
        consumed += 1
        if first == b"\r":
            break
        descriptor = first + source.read(31)
        consumed += 31
        name = descriptor[:11].split(b"\x00", 1)[0].decode("ascii").strip()
        fields.append((name, descriptor[16]))
    source.read(max(header_length - consumed, 0))

    rows = []
    for _ in range(record_count):
        record = source.read(record_length)
        if len(record) < record_length:
            break
        if record[:1] == b"*":
            continue
        offset = 1
        row = {}
        for name, length in fields:
            row[name] = record[offset : offset + length].decode(encoding).strip()
            offset += length
        rows.append(row)
    return rows


def _kilometer(row: dict[str, str]) -> float | None:
    values = [parse_float(row.get(k)) for k in ("HSTART_POS", "HEND_POS", "HSTART_NEG", "HEND_NEG")]
    values = [v for v in values if v is not None and v >= 0]
    return sum(values) / len(values) / 10.0 if values else None


@dataclass(frozen=True)
class Extract:
    places: list[RoadPlace]
    segments: list[RoadSegment]


def extract(rows: list[dict[str, str]], country: str = "Nederland") -> Extract:
    by_id = {row.get("LOC_NR", ""): row for row in rows}

    def country_of(row: dict[str, str]) -> str | None:
        current = row
        for _ in range(12):
            area = by_id.get(current.get("AREA_REF", ""))
            if area is None:
                return None
            if area.get("LOC_TYPE") == "A3.0":
                return area.get("FIRST_NAME")
            current = area
        return None

    places = []
    for row in rows:
        kind = _KINDS.get(row.get("LOC_TYPE", ""))
        road = row.get("ROADNUMBER", "")
        if kind is None or not road or row.get("HECTO_CHAR", ""):
            continue
        km = _kilometer(row)
        name = row.get("FIRST_NAME", "").replace(";", ",")
        if km is None or not name or country_of(row) != country:
            continue
        exit_number = row.get("EXIT_NR", "") or None
        # Een aansluiting zonder afritnummer is in de praktijk een kruising op een N-weg.
        if row.get("LOC_TYPE") == "P1.12" and exit_number is None:
            kind = PlaceKind.CROSSING
        places.append(RoadPlace(road, km, kind, exit_number, name, parse_int(row.get("LIN_REF")) or 0))

    votes: dict[str, list[int]] = {}
    for row in rows:
        loc_type = row.get("LOC_TYPE", "")
        if not loc_type.startswith("P") or loc_type == "P1.14":
            continue
        following = by_id.get(row.get("POS_OFF", ""))
        if following is None or following.get("LIN_REF") != row.get("LIN_REF"):
            continue
        a, b = _kilometer(row), _kilometer(following)
        if a is None or b is None or a == b:
            continue
        votes.setdefault(row.get("LIN_REF", ""), [0, 0])[0 if b > a else 1] += 1

    segments = []
    for segment_id in sorted({p.segment for p in places}):
        row = by_id.get(str(segment_id))
        if row is None:
            continue
        up, down = votes.get(str(segment_id), [0, 0])
        direction = True if up > 2 * down else False if down > 2 * up else None
        segments.append(
            RoadSegment(
                segment_id,
                row.get("ROADNUMBER", ""),
                row.get("FIRST_NAME", "").replace(";", ","),
                row.get("SECND_NAME", "").replace(";", ","),
                direction,
            )
        )
    return Extract(sorted(places, key=lambda p: (p.road, p.kilometer)), segments)


def write(result: Extract, out: TextIO, source: str) -> None:
    """Schrijft het uittreksel in het formaat van `PlaceIndex.parse`."""
    out.write(f"# Plaatsnamen langs de weg uit {source} (NDW open data).\n")
    out.write(
        "# Gemaakt met vrijbaan-generate-places of ./gradlew :core:generatePlaces; formaat: zie PlaceIndex.\n"
    )
    for s in result.segments:
        direction = {True: "1", False: "-1", None: "0"}[s.km_increases_towards_to]
        out.write(f"S;{s.id};{s.road};{s.from_name};{s.to_name};{direction}\n")
    for p in result.places:
        out.write(f"P;{p.road};{p.kilometer:.3f};{p.kind.value};{p.exit_number or ''};{p.name};{p.segment}\n")
