"""Tijdafhankelijke maximumsnelheden uit OpenStreetMap (`maxspeed:conditional`).

Ondersteunt de vormen die bij Nederlandse trajectcontroles voorkomen:

- `130 @ (19:00-06:00)`: tijdvak, ook over middernacht;
- `100 @ Mo-Fr 06:00-10:00,15:00-19:00`: met dagen.

Meerdere regels staan achter elkaar met `;`; de eerste die nu geldt, wint. Een regel met een voorwaarde
die Vrijbaan niet kan beoordelen (tekst tussen aanhalingstekens, zoals "bij grote verkeersdrukte") telt
niet: dan geldt de basissnelheid en meldt [effective_speed] dat de borden beslissen.
"""

from __future__ import annotations

import re
from dataclasses import dataclass
from datetime import datetime, time
from zoneinfo import ZoneInfo

AMSTERDAM = ZoneInfo("Europe/Amsterdam")
_DAYS = ["Mo", "Tu", "We", "Th", "Fr", "Sa", "Su"]
_DAYS_NL = {"Mo": "ma", "Tu": "di", "We": "wo", "Th": "do", "Fr": "vr", "Sa": "za", "Su": "zo"}
_RULE = re.compile(r"^\s*(\d{2,3})\s*@\s*\(?\s*(.*?)\s*\)?\s*$")
_RANGE = re.compile(r"(\d{1,2}):(\d{2})\s*-\s*(\d{1,2}):(\d{2})")


@dataclass(frozen=True)
class SpeedNow:
    kmh: int | None
    #: Leesbare uitleg als er meer speelt dan de basissnelheid, bijv. "19:00-06:00 130, anders 100".
    note: str | None = None
    #: True als een regel geldt die Vrijbaan niet kan beoordelen; de borden langs de weg beslissen.
    depends_on_signs: bool = False


def _days(spec: str) -> set[int] | None:
    """`Mo-Fr`, `Sa,Su` of `Mo-Fr,Su` → weekdagnummers (0 = maandag); None als er geen dagen staan."""
    days: set[int] = set()
    for part in spec.split(","):
        part = part.strip()
        if "-" in part:
            a, b = part.split("-", 1)
            if a not in _DAYS or b not in _DAYS:
                return None
            i, j = _DAYS.index(a), _DAYS.index(b)
            days.update(range(i, j + 1) if i <= j else [*range(i, 7), *range(0, j + 1)])
        elif part in _DAYS:
            days.add(_DAYS.index(part))
        else:
            return None
    return days


def _matches(condition: str, now: datetime) -> bool | None:
    """Of de voorwaarde nu geldt; None als hij niet te beoordelen is."""
    if '"' in condition:
        return None
    ranges = list(_RANGE.finditer(condition))
    if not ranges:
        return None
    before = condition[: ranges[0].start()].strip()
    days = _days(before) if before else set(range(7))
    if days is None:
        return None
    clock = now.time()
    for r in ranges:
        start, end = time(int(r[1]) % 24, int(r[2])), time(int(r[3]) % 24, int(r[4]))
        if start <= end:
            if now.weekday() in days and start <= clock < end:
                return True
        else:
            # Over middernacht: het stuk na middernacht hoort bij de dag ervoor.
            if (now.weekday() in days and clock >= start) or (
                (now.weekday() - 1) % 7 in days and clock < end
            ):
                return True
    return False


def _describe(condition: str) -> str:
    text = condition.split('"')[0].strip()
    for en, nl in _DAYS_NL.items():
        text = text.replace(en, nl)
    return text.replace(",", ", ")


def effective_speed(base: int | None, conditional: str | None, now: datetime | None = None) -> SpeedNow:
    if not conditional:
        return SpeedNow(base)
    now = (now or datetime.now(AMSTERDAM)).astimezone(AMSTERDAM)
    notes = []
    depends = False
    current = base
    for rule in conditional.split(";"):
        match = _RULE.match(rule)
        if not match:
            continue
        speed, condition = int(match[1]), match[2]
        verdict = _matches(condition, now)
        if verdict is None:
            depends = True
            notes.append(f"{speed} {_describe(condition)} bij drukte (zie borden)")
        else:
            notes.append(f"{speed} {_describe(condition)}")
            if verdict and current == base:
                current = speed
    note = "; ".join(notes) + (f", anders {base}" if base is not None and notes else "")
    return SpeedNow(current, note or None, depends)
