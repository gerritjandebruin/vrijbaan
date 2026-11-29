"""Parser voor de NDW-feed trafficspeed (DATEX II v2, MeasuredDataPublication).

Per meetlocatie publiceert NDW een snelheid per rijstrook én per voertuigklasse. Elke waarde weegt mee
naar `numberOfInputValuesUsed` (het aantal voertuigen waarover NDW middelde); waarden zonder voertuigen
tellen niet mee. De snelweglussen (MONIBAS) geven dat attribuut niet, maar publiceren per strook een
intensiteit direct gevolgd door de snelheid: daar weegt de snelheid naar de intensiteit ervoor. Is geen
van beide bekend, dan telt de waarde als één voertuig.

Waarden met `<dataError>true</dataError>` tellen nergens mee, ook niet als intensiteit 0: anders lijkt
een kapotte lus een lege weg. Snelheden onder 0 (NDW: -1 = geen meting) worden genegeerd.
"""

from __future__ import annotations

from typing import IO

from lxml import etree

from ..model import SpeedMeasurement, parse_float, parse_int
from ._xml import local, records, text

_NAMES = (
    "measuredValue",
    "measurementSiteReference",
    "measurementTimeDefault",
    "vehicleFlow",
    "vehicleFlowRate",
    "averageVehicleSpeed",
    "speed",
    "dataError",
)
_TAGS = tuple(f"{{*}}{n}" for n in _NAMES)


class _Site:
    """Telt de waarden van één meetlocatie op, in documentvolgorde."""

    __slots__ = ("by_index", "flow_sum", "has_flow", "preceding_flow", "weight_total", "weighted_sum")

    def __init__(self) -> None:
        self.weighted_sum = self.weight_total = 0.0
        self.flow_sum = 0
        self.has_flow = False
        self.preceding_flow: int | None = None
        self.by_index: dict[int, float] = {}

    def add_flow(self, flow: float | None, error: bool) -> None:
        flow_int = int(flow) if flow is not None and not error and flow >= 0 else None
        if flow_int is not None:
            self.flow_sum += flow_int
            self.has_flow = True
        self.preceding_flow = flow_int

    def add_speed(self, speed: float | None, error: bool, weight: int | None, index: int | None) -> None:
        if weight is None:
            weight = self.preceding_flow if self.preceding_flow is not None else 1
        if not error and speed is not None and speed >= 0 and weight > 0:
            self.weighted_sum += speed * weight
            self.weight_total += weight
            if index is not None:
                self.by_index[index] = speed
        self.preceding_flow = None


def _site(site: etree._Element) -> SpeedMeasurement | None:
    site_id = measurement_time = None
    totals = _Site()
    # Eén keer langs de elementen die ertoe doen; lxml filtert in C. Een waarde (vehicleFlow of
    # averageVehicleSpeed) komt vóór zijn kinderen langs, dus hij wordt pas afgerond bij de volgende.
    kind: str | None = None
    value: float | None = None
    error = False
    weight: int | None = None
    index: int | None = None

    def finish() -> None:
        if kind == "vehicleFlow":
            totals.add_flow(value, error)
        elif kind == "averageVehicleSpeed":
            totals.add_speed(value, error, weight, index)

    for element in site.iter(*_TAGS):
        n = local(element)
        if n == "measuredValue":
            # Genest (measuredValue > measuredValue); alleen het buitenste draagt de index.
            # De vorige waarde eerst afronden, anders krijgt hij de index van deze.
            if (raw := element.get("index")) is not None:
                finish()
                kind = None
                index = parse_int(raw)
        elif n == "vehicleFlow" or n == "averageVehicleSpeed":
            finish()
            kind, value, error = n, None, False
            weight = parse_int(element.get("numberOfInputValuesUsed")) if n == "averageVehicleSpeed" else None
        elif n == "speed" or n == "vehicleFlowRate":
            if kind is not None:
                value = parse_float(element.text)
        elif n == "dataError":
            if kind is not None and (element.text or "").strip().lower() == "true":
                error = True
        elif n == "measurementSiteReference":
            site_id = element.get("id") or site_id
        elif n == "measurementTimeDefault":
            measurement_time = text(element) or measurement_time
    finish()
    if site_id is None:
        return None
    return SpeedMeasurement(
        site_id=site_id,
        average_speed_kmh=totals.weighted_sum / totals.weight_total if totals.weight_total > 0 else None,
        flow_vehicles_per_hour=totals.flow_sum if totals.has_flow else None,
        measurement_time=measurement_time,
        speeds_by_index=tuple(sorted(totals.by_index.items())),
    )


def parse_speed_measurements(source: IO[bytes]) -> list[SpeedMeasurement]:
    return [m for site in records(source, "siteMeasurements") if (m := _site(site)) is not None]
