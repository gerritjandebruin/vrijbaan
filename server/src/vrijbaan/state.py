"""De actuele stand van de NDW-gegevens, één keer per minuut ververst en gedeeld door alle aanvragen.

Hetzelfde werk dat de ClosuresViewModel op de telefoon deed, maar één keer voor iedereen: borden en
snelheden ophalen (voorwaardelijk, dus bij 304 niets downloaden), koppelen aan locaties en files
detecteren. Een mislukte ronde wist niets: verouderd met vermelding is bruikbaarder dan leeg.
"""

from __future__ import annotations

import logging
import math
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass, field, replace

from .ahead import RoadSpeed, resolve_road_speeds
from .bridges import Bridge, resolve_bridges
from .incidents import RoadIncident, resolve_incidents
from .jams import JamDetector, TrafficJam
from .model import ClosedLane, LocationTable, MatrixSignal, SpeedMeasurement, detect_closures
from .ndw import NdwClient
from .ndw.client import NOT_MODIFIED
from .ndw.situations import Situation
from .places import PlaceIndex
from .planned import PlannedClosure, resolve_planned
from .position import RoadMatcher
from .roads import RoadLine, fetch_network
from .sections import Section, SectionIndex, fetch_sections
from .settings import Settings
from .speedlimits import SpeedLimitIndex, build_rules, fetch_speed_records

log = logging.getLogger(__name__)
_detector = JamDetector()


@dataclass(frozen=True)
class Snapshot:
    """Een samenhangende stand; wordt in zijn geheel vervangen, zodat een aanvraag nooit een halve ziet."""

    table: LocationTable = field(default_factory=LocationTable)
    matcher: RoadMatcher | None = None
    signals: list[MatrixSignal] = field(default_factory=list)
    closures: list[ClosedLane] = field(default_factory=list)
    #: Ruw bewaard, zodat ze opnieuw gekoppeld kunnen worden als de configuratietabel binnenkomt.
    measurements: list[SpeedMeasurement] = field(default_factory=list)
    speeds: list[RoadSpeed] = field(default_factory=list)
    jams: list[TrafficJam] = field(default_factory=list)
    #: Incidenten en werk in uitvoering die nu gelden, gekoppeld aan weg en kilometer.
    incidents: list[RoadIncident] = field(default_factory=list)
    #: Laatste geslaagde ronde, ook als die niets nieuws opleverde (304).
    updated_at: float | None = None
    #: Wanneer NDW de versie publiceerde die nu geldt (Last-Modified).
    signals_published_at: float | None = None
    speeds_published_at: float | None = None

    @property
    def ready(self) -> bool:
        return self.matcher is not None and self.updated_at is not None

    def with_measurements(self, measurements: list[SpeedMeasurement]) -> Snapshot:
        return replace(
            self,
            measurements=measurements,
            speeds=resolve_road_speeds(measurements, self.table),
            jams=_detector.detect(measurements, self.table),
        )


class FeedState:
    def __init__(self, settings: Settings, client: NdwClient | None = None):
        self.settings = settings
        self.client = client or NdwClient()
        self.places = PlaceIndex()
        self.snapshot = Snapshot()
        self.last_error: str | None = None
        self.last_refresh_seconds: float | None = None
        self.sections: list[Section] = []
        self.sections_loaded_at: float | None = None
        self.network: list[RoadLine] = []
        self.network_loaded_at: float | None = None
        self.speed_records: list[dict] = []
        self.speed_limits = SpeedLimitIndex([])
        self.speed_limits_loaded_at: float | None = None
        self._section_index: SectionIndex | None = None
        self.situations: list[Situation] = []
        self.bridge_openings: list[Situation] = []
        self.bridges: list[Bridge] = []
        self.planned_works: list[Situation] = []
        self.planned: list[PlannedClosure] = []
        self.situations_published_at: float | None = None
        self._lock = threading.Lock()

    def load_places(self) -> None:
        try:
            self.places = PlaceIndex.load(self.settings.places_file)
        except OSError as e:
            log.warning("Geen plaatsnamen (%s); alleen hectometrering", e)

    def set_location_table(self, table: LocationTable) -> None:
        matcher = RoadMatcher(table, network=self.network)
        with self._lock:
            self.snapshot = replace(
                self.snapshot,
                table=table,
                matcher=matcher,
                incidents=resolve_incidents(self.situations, matcher, time.time()),
            ).with_measurements(self.snapshot.measurements)
        self.bridges = resolve_bridges(self.bridge_openings, matcher)
        self.planned = resolve_planned(self.planned_works, matcher)
        log.info("Configuratietabel: %d meetlocaties, %d met positie", len(table), len(table.positioned))

    def load_location_table(self) -> None:
        cache = self.settings.data_dir / "measurement.xml.gz"
        self.set_location_table(
            self.client.fetch_location_table(cache, self.settings.location_table_max_age_seconds)
        )

    def load_network(self) -> None:
        """De hoofdrijbanen uit het NWB (gecachet, hooguit een week oud); bouwt de wegkoppeling opnieuw."""
        # "-2": met het wegvak-id, waaraan de maximumsnelheden hangen; een oudere cache heeft het niet.
        self.network = fetch_network(
            self.settings.data_dir / "nwb-hoofdrijbanen-2.json", self.settings.network_max_age_seconds
        )
        self.network_loaded_at = time.time()
        self.speed_limits = SpeedLimitIndex(build_rules(self.speed_records, self.network))
        log.info("NWB: %d hoofdrijbaanwegvakken", len(self.network))
        if self.snapshot.matcher is not None:
            matcher = RoadMatcher(self.snapshot.table, network=self.network)
            incidents = resolve_incidents(self.situations, matcher, time.time())
            with self._lock:
                self.snapshot = replace(self.snapshot, matcher=matcher, incidents=incidents)
            self.bridges = resolve_bridges(self.bridge_openings, matcher)
            self.planned = resolve_planned(self.planned_works, matcher)
        self.planned = resolve_planned(self.planned_works, matcher)

    def load_speed_limits(self) -> None:
        """De maximumsnelheden van RWS (gecachet, hooguit een week oud), gekoppeld aan de NWB-weglijnen."""
        self.speed_records = fetch_speed_records(
            self.settings.data_dir / "maximumsnelheden.json", self.settings.speed_limits_max_age_seconds
        )
        self.speed_limits = SpeedLimitIndex(build_rules(self.speed_records, self.network))
        self.speed_limits_loaded_at = time.time()
        log.info("Maximumsnelheden: %d regels, %d gekoppeld", len(self.speed_records), len(self.speed_limits))

    def speed_limits_due(self) -> bool:
        loaded = self.speed_limits_loaded_at
        return loaded is None or time.time() - loaded >= self.settings.speed_limits_max_age_seconds

    def network_due(self) -> bool:
        loaded = self.network_loaded_at
        return loaded is None or time.time() - loaded >= self.settings.network_max_age_seconds

    def load_sections(self) -> None:
        """Trajectcontroles uit OpenStreetMap (gecachet, hooguit een week oud)."""
        cache = self.settings.data_dir / "trajectcontroles.json"
        self.sections = fetch_sections(cache, self.settings.sections_max_age_seconds)
        self.sections_loaded_at = time.time()
        self._section_index = None
        log.info("Trajectcontroles: %d uit OpenStreetMap", len(self.sections))

    def sections_due(self) -> bool:
        loaded = self.sections_loaded_at
        return loaded is None or time.time() - loaded >= self.settings.sections_max_age_seconds

    def section_index(self) -> SectionIndex:
        """Opnieuw gebouwd zodra de trajecten of de wegkoppeling (configuratietabel) veranderen."""
        matcher = self.snapshot.matcher
        index = self._section_index
        if index is None or index.matcher is not matcher:
            index = SectionIndex(self.sections, matcher)
            self._section_index = index
        return index

    def refresh_bridges(self) -> bool:
        """Haalt de geplande brugopeningen op als er een nieuwe versie is; True als hij nieuw was."""
        result = self.client.fetch_bridge_openings_if_changed()
        if result.value is not None:
            self.bridge_openings = result.value
        if result.value is not None or not self.bridges:
            self.bridges = resolve_bridges(self.bridge_openings, self.snapshot.matcher)
        return result.modified

    def refresh_planned(self) -> bool:
        """Haalt de geplande afsluitingen op als er een nieuwe versie is; True als hij nieuw was."""
        result = self.client.fetch_planned_if_changed()
        if result.value is not None:
            self.planned_works = result.value
            self.planned = resolve_planned(self.planned_works, self.snapshot.matcher)
        return result.modified

    def refresh_situations(self) -> bool:
        """Haalt `actueel_beeld` op als er een nieuwe versie is en koppelt opnieuw; True als hij nieuw was.

        Ook zonder nieuwe versie wordt opnieuw gekoppeld: een werkvak dat net afloopt, valt dan weg.
        """
        result = self.client.fetch_situations_if_changed()
        if result.value is not None:
            self.situations = result.value
            self.situations_published_at = result.published_at
        incidents = resolve_incidents(self.situations, self.snapshot.matcher, time.time())
        with self._lock:
            self.snapshot = replace(self.snapshot, incidents=incidents)
        return result.modified

    def refresh(self, fetch_signals: bool = True, fetch_speeds: bool = True) -> tuple[bool, bool]:
        """Eén ronde over de gevraagde feeds; geeft per feed (borden, snelheden) of er een nieuwe versie was.

        Gooit bij een fout; de vorige stand blijft dan staan.
        """
        started = time.monotonic()
        # Beide feeds tegelijk: het downloaden overlapt, en lxml parseert grotendeels buiten de GIL.
        with ThreadPoolExecutor(max_workers=2) as pool:
            client = self.client
            signals_job = pool.submit(client.fetch_matrix_signals_if_changed) if fetch_signals else None
            speeds_job = pool.submit(client.fetch_speed_measurements_if_changed) if fetch_speeds else None
            signals = signals_job.result() if signals_job else NOT_MODIFIED
            measurements = speeds_job.result() if speeds_job else NOT_MODIFIED
        with self._lock:
            new = replace(self.snapshot, updated_at=time.time())
            if signals.value is not None:
                new = replace(
                    new,
                    signals=signals.value,
                    closures=detect_closures(signals.value),
                    signals_published_at=signals.published_at,
                )
            if measurements.value is not None:
                new = replace(
                    new.with_measurements(measurements.value), speeds_published_at=measurements.published_at
                )
            self.snapshot = new
        self.last_refresh_seconds = time.monotonic() - started
        self.last_error = None
        log.info(
            "Ronde in %.1f s: borden %s, snelheden %s",
            self.last_refresh_seconds,
            "nieuw" if signals.modified else "304",
            "nieuw" if measurements.modified else "304",
        )
        return signals.modified, measurements.modified


def seconds_until_next(now: float, interval: float, offset: float) -> float:
    """Tijd tot het volgende ophaalmoment: elke `interval` seconden, `offset` seconden na de hele minuut.

    NDW publiceert beide feeds eens per minuut, rond :10. Net daarna ophalen houdt de data hooguit een
    paar seconden oud, in plaats van tot ruim een minuut bij een interval dat los daarvan loopt.
    """
    next_moment = (math.floor((now - offset) / interval) + 1) * interval + offset
    return next_moment - now
