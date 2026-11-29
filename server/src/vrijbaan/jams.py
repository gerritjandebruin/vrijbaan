"""Files uit snelheidsmetingen, en de koppeling met afsluitingen op de matrixborden."""

from __future__ import annotations

from dataclasses import dataclass
from itertools import groupby

from .model import Carriageway, ClosedLane, LocationTable, SpeedMeasurement


@dataclass(frozen=True)
class TrafficJam:
    """Een aaneengesloten wegvak waar het verkeer langzaam rijdt."""

    road: str
    carriageway: Carriageway
    km_from: float
    km_to: float
    min_speed_kmh: float
    average_speed_kmh: float
    measurement_count: int

    @property
    def length_km(self) -> float:
        return self.km_to - self.km_from


class JamDetector:
    """Clustert langzame meetpunten tot files.

    :param slow_speed_threshold_kmh: onder deze snelheid telt een meetpunt als file.
    :param max_gap_km: meetpunten die hooguit zo ver uit elkaar liggen, horen bij dezelfde file.
    :param min_measurements: minimum aantal langzame meetpunten; filtert ruis van één lus.
    """

    def __init__(
        self, slow_speed_threshold_kmh: float = 50.0, max_gap_km: float = 2.0, min_measurements: int = 2
    ):
        self.slow = slow_speed_threshold_kmh
        self.max_gap_km = max_gap_km
        self.min_measurements = min_measurements

    def detect(
        self, measurements: list[SpeedMeasurement], table: LocationTable | None = None
    ) -> list[TrafficJam]:
        table = table or LocationTable()
        points: list[tuple[str, Carriageway, float, float]] = []
        for m in measurements:
            if m.average_speed_kmh is None:
                continue
            location = table.resolve(m.site_id)
            if location is None or m.average_speed_kmh >= self.slow:
                continue
            # Lage snelheid zonder passerend verkeer is een leeg of afgesloten wegvak, geen file.
            if m.flow_vehicles_per_hour == 0:
                continue
            points.append((location.road, location.carriageway, location.kilometer, m.average_speed_kmh))

        jams: list[TrafficJam] = []
        points.sort(key=lambda p: (p[0], p[1].value, p[2]))
        for (road, side), group in groupby(points, key=lambda p: (p[0], p[1])):
            for cluster in self._cluster([(p[2], p[3]) for p in group]):
                if len(cluster) < self.min_measurements:
                    continue
                speeds = [s for _, s in cluster]
                jams.append(
                    TrafficJam(
                        road=road,
                        carriageway=side,
                        km_from=cluster[0][0],
                        km_to=cluster[-1][0],
                        min_speed_kmh=min(speeds),
                        average_speed_kmh=sum(speeds) / len(speeds),
                        measurement_count=len(cluster),
                    )
                )
        return sorted(jams, key=lambda j: (j.road, j.km_from))

    def _cluster(self, sorted_points: list[tuple[float, float]]) -> list[list[tuple[float, float]]]:
        clusters: list[list[tuple[float, float]]] = []
        for point in sorted_points:
            if clusters and point[0] - clusters[-1][-1][0] <= self.max_gap_km:
                clusters[-1].append(point)
            else:
                clusters.append([point])
        return clusters


@dataclass(frozen=True)
class JamWithClosures:
    """Een file met de afsluitingen die erin of er vlak verderop hangen."""

    jam: TrafficJam
    closures_ahead: list[ClosedLane]


def _sides_match(a: Carriageway, b: Carriageway) -> bool:
    return a == Carriageway.UNKNOWN or b == Carriageway.UNKNOWN or a == b


class ClosureCorrelator:
    """Koppelt files aan afsluitingen op dezelfde weg, in rijrichting tot `lookahead_km` voorbij de kop."""

    def __init__(self, lookahead_km: float = 5.0):
        self.lookahead_km = lookahead_km

    def correlate(self, jams: list[TrafficJam], closures: list[ClosedLane]) -> list[JamWithClosures]:
        result = []
        for jam in jams:
            if jam.carriageway == Carriageway.RIGHT:
                low, high = jam.km_from, jam.km_to + self.lookahead_km
            elif jam.carriageway == Carriageway.LEFT:
                low, high = jam.km_from - self.lookahead_km, jam.km_to
            else:
                low, high = jam.km_from - self.lookahead_km, jam.km_to + self.lookahead_km
            low, high = min(low, high), max(low, high)
            result.append(
                JamWithClosures(
                    jam,
                    [
                        c
                        for c in closures
                        if (c.location.road or "").upper() == jam.road.upper()
                        and c.location.kilometer is not None
                        and low <= c.location.kilometer <= high
                        and _sides_match(c.location.carriageway, jam.carriageway)
                    ],
                )
            )
        return result
