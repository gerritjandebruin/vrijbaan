"""HTTP-API voor de webapp (en later de Android-app).

    uv run uvicorn vrijbaan.api:app --host 0.0.0.0 --port 8000

- `GET /api/ahead`: wat ligt er vóór je, voor één GPS-positie. Een paar KB in plaats van de ~2 MB
  aan feeds die de telefoon anders elke minuut zelf zou ophalen.
- `GET /api/overview`: landelijke files met de afsluitingen erin of vlak verderop, en alle afsluitingen.
- `GET /api/health`: hoe vers de gegevens zijn.

De server houdt per client niets bij. De rijrichting volgt uit het verloop van de hectometrering, dus
de client stuurt de `tracker` uit het vorige antwoord terug (`road`, `anchor_km`, `direction`), en ook
zijn laatst bekende kompasrichting als hij stilstaat.
"""

from __future__ import annotations

import asyncio
import logging
import os
import time
from contextlib import asynccontextmanager, suppress
from datetime import datetime
from importlib import metadata
from typing import Annotated, Any, Literal

from fastapi import FastAPI, Header, HTTPException, Query
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel, Field, model_validator

from .ahead import GantryAhead, IncidentAhead, RoadAhead, RoadAheadBuilder, SlowStretch
from .bridges import BridgeAhead, bridges_ahead
from .feedback import FEEDBACK_FILE, MAX_TEXT, FeedbackFull, FeedbackStore, read_token, token_matches
from .incidents import IncidentKind
from .jams import ClosureCorrelator
from .model import Carriageway, ClosedLane
from .ndw import NdwRateLimited
from .notify import FeedbackNotifier
from .places import PlaceIndex, RoadPlace, places_label
from .planned import OVERVIEW_HORIZON_SECONDS, PlannedAhead, PlannedClosure, planned_ahead
from .position import DirectionTracker
from .sections import ATTRIBUTION, SectionAhead
from .settings import Settings
from .speedrules import AMSTERDAM, SpeedNow, effective_speed
from .state import FeedState, seconds_until_next

log = logging.getLogger(__name__)
_correlator = ClosureCorrelator()


def _r(value: float | None, digits: int = 3) -> float | None:
    return None if value is None else round(value, digits)


def _age(moment: float | None) -> float | None:
    return None if moment is None else round(time.time() - moment)


def _place(place: RoadPlace | None) -> dict[str, Any] | None:
    if place is None:
        return None
    return {"label": place.label, "name": place.name, "kind": place.kind.value, "km": _r(place.kilometer)}


def _cause(kind: IncidentKind | None) -> dict[str, Any]:
    """Reden van een file of afsluiting; `cause_label` is het woord dat de app toont."""
    return {"cause": kind.value if kind else None, "cause_label": kind.label if kind else None}


def _incident(ahead: RoadAhead, incident: IncidentAhead) -> dict[str, Any]:
    return {
        "type": "incident",
        "distance_km": _r(incident.distance_km),
        "until_distance_km": _r(incident.until_distance_km),
        "km": _r(ahead.kilometer_at(incident.distance_km)),
        "kind": incident.kind.value,
        "label": incident.kind.label,
    }


def _bridge(bridge: BridgeAhead, places: PlaceIndex, road: str) -> dict[str, Any]:
    near = places.nearest(road, bridge.kilometer, max_km=1.5)
    return {
        "type": "bridge",
        "distance_km": _r(bridge.distance_km),
        "until_distance_km": _r(bridge.distance_km),
        "km": _r(bridge.kilometer),
        "is_open": bridge.is_open,
        "opens_at": bridge.opens_at,
        "closes_at": bridge.closes_at,
        "near": _place(near),
    }


def _planned(closure: PlannedClosure, places: PlaceIndex, now: float) -> dict[str, Any]:
    return {
        "road": closure.road,
        "carriageway": closure.carriageway.value,
        "km_from": _r(closure.km_low),
        "km_to": _r(closure.km_high),
        "start": closure.start,
        "end": closure.end,
        "active": closure.active_at(now),
        "kind": closure.kind,
        "label": closure.label,
        "towards": places.describe(
            closure.road, (closure.km_low + closure.km_high) / 2, closure.carriageway
        ).towards,
        "between": places_label(
            *places.between(closure.road, closure.km_low, closure.km_high, closure.carriageway)
        ),
    }


def _planned_ahead(item: PlannedAhead, now: float) -> dict[str, Any]:
    c = item.closure
    return {
        "type": "planned",
        "distance_km": _r(item.distance_km),
        "until_distance_km": _r(item.until_distance_km),
        "km": _r(c.km_high if c.carriageway == Carriageway.LEFT else c.km_low),
        "start": c.start,
        "end": c.end,
        "active": c.active_at(now),
        "label": c.label,
    }


def _item(ahead: RoadAhead, item: GantryAhead | SlowStretch) -> dict[str, Any]:
    common = {
        "distance_km": _r(item.distance_km),
        "until_distance_km": _r(item.until_distance_km),
        "km": _r(ahead.kilometer_at(item.distance_km)),
        **_cause(item.cause),
    }
    if isinstance(item, GantryAhead):
        return {
            "type": "gantry",
            **common,
            "gantry_count": item.gantry_count,
            "has_closure": item.has_closure,
            "speed_limit_kmh": item.speed_limit_kmh,
            "lanes": [
                {"lane": lane.lane, "aspect": lane.aspect.value, "speed_limit_kmh": lane.speed_limit_kmh}
                for lane in item.lanes
            ],
        }
    return {
        "type": "slow",
        **common,
        "level": item.level.value,
        "is_here": item.is_here,
        "average_speed_kmh": _r(item.average_speed_kmh, 1),
        "min_speed_kmh": _r(item.min_speed_kmh, 1),
        "lanes": _lanes(item.lane_speeds),
        "delay_minutes": _r(item.delay_minutes, 1),
    }


def _sections(sections: list[SectionAhead], ahead: RoadAhead | None = None) -> list[dict[str, Any]]:
    result = []
    for s in sections:
        speed = effective_speed(s.section.max_speed_kmh, s.section.max_speed_conditional)
        result.append(_section(s, speed, _matrix_speeds(s, speed.kmh, ahead)))
    return result


def _matrix_speeds(s: SectionAhead, limit: int | None, ahead: RoadAhead | None) -> list[int]:
    """Snelheden op matrixborden binnen het traject die afwijken van het maximum.

    Volgens het OM staat een trajectcontrole uit zodra de borden een afwijkende snelheid tonen; dan
    geldt het bord. Telt mee: het laatst gepasseerde portaal als je erin zit, en de portalen vóór je
    tussen begin en eind van het traject.
    """
    if ahead is None:
        return []
    speeds = set()
    if s.is_here and ahead.sign_here_kmh is not None:
        speeds.add(ahead.sign_here_kmh)
    for item in ahead.items:
        if not isinstance(item, GantryAhead) or item.speed_limit_kmh is None:
            continue
        if item.distance_km <= s.until_distance_km and item.until_distance_km >= s.distance_km:
            speeds.add(item.speed_limit_kmh)
    return sorted(v for v in speeds if v != limit)


def _section(s: SectionAhead, speed: SpeedNow, matrix_speeds: list[int] | None = None) -> dict[str, Any]:
    return {
        "name": s.section.name,
        "road": s.section.road,
        "distance_km": _r(s.distance_km),
        "until_distance_km": _r(s.until_distance_km),
        "length_km": _r(s.length_km),
        "section_count": s.section_count,
        "is_here": s.is_here,
        # Wat nu geldt, met tijdregels uit OpenStreetMap toegepast (Europe/Amsterdam).
        "max_speed_kmh": speed.kmh,
        "max_speed_base_kmh": s.section.max_speed_kmh,
        "max_speed_note": speed.note,
        "max_speed_depends_on_signs": speed.depends_on_signs,
        "max_speed_conditional": s.section.max_speed_conditional,
        # Afwijkende snelheden op matrixborden in het traject: dan staat de trajectcontrole uit (OM).
        "matrix_speeds_kmh": matrix_speeds or [],
        # De huidige sectie: het OM middelt per sectie, niet over het hele traject.
        "section_osm_id": s.section.osm_id,
        "section_until_km": _r(s.section_until_km),
        "section_length_km": _r(s.section.length_km),
        "osm_id": s.section.osm_id,
        "source": ATTRIBUTION,
    }


def _lanes(lane_speeds: tuple[tuple[int, float], ...]) -> list[dict[str, Any]]:
    """Snelheid per rijstrook, alleen als er meer dan één strook bekend is."""
    if len(lane_speeds) < 2:
        return []
    return [{"lane": lane, "average_speed_kmh": _r(speed, 0)} for lane, speed in lane_speeds]


def _closure(closure: ClosedLane, places: PlaceIndex) -> dict[str, Any]:
    loc = closure.location
    towards = near = None
    if loc.road and loc.kilometer is not None:
        if loc.carriageway != Carriageway.UNKNOWN:
            towards = places.describe(loc.road, loc.kilometer, loc.carriageway).towards
        near = places.nearest(loc.road, loc.kilometer, max_km=1.5)
    return {
        "sign_id": closure.signal.unit_id,
        "road": loc.road,
        "carriageway": loc.carriageway.value,
        "km": _r(loc.kilometer),
        "lane": loc.lane,
        "aspect": closure.signal.aspect.value,
        "hard": closure.is_hard_closure,
        "towards": towards,
        "near": _place(near),
    }


def _version() -> str:
    """De versie van het image (tag), anders die van het pakket."""
    if version := os.environ.get("VRIJBAAN_VERSION"):
        return version
    try:
        return metadata.version("vrijbaan-server")
    except metadata.PackageNotFoundError:
        return "dev"


class FeedbackIn(BaseModel):
    """Een melding uit de app of de webapp. Positie en het laatste antwoord zijn optioneel."""

    text: str = Field("", max_length=MAX_TEXT)
    #: `mark` komt van de knop Markeer in de melding van de app: "hier ging iets mis", zonder tekst.
    category: Literal["sign", "jam", "position", "alert", "other", "mark"] | None = None
    client: Literal["android", "ios", "web"]
    version: str | None = Field(None, max_length=40)
    lat: float | None = Field(None, ge=-90, le=90)
    lon: float | None = Field(None, ge=-180, le=180)
    accuracy_m: float | None = Field(None, ge=0)
    bearing: float | None = Field(None, ge=0, lt=360)
    speed_kmh: float | None = Field(None, ge=0)
    #: Het laatste antwoord van /api/ahead dat de app toonde.
    ahead: dict[str, Any] | None = None

    @model_validator(mode="after")
    def _iets_te_melden(self) -> FeedbackIn:
        if not self.text.strip() and self.category is None:
            raise ValueError("geef een tekst of een categorie")
        return self


def create_app(state: FeedState | None = None, *, background: bool = True) -> FastAPI:
    settings = state.settings if state else Settings()
    state = state or FeedState(settings)

    async def keep_sections() -> None:
        """Trajectcontroles bij het starten en daarna wekelijks.

        Mislukt het ophalen en is er nog niets, dan na 5 minuten opnieuw; staat er al een (oudere) lijst,
        dan na een uur.
        """
        while True:
            # De NWB-weglijnen eerst geprobeerd in keep_fresh, vóór de configuratietabel; hier wekelijks.
            if state.network_loaded_at is not None and state.network_due():
                try:
                    await asyncio.to_thread(state.load_network)
                except Exception as e:  # noqa: BLE001 - de vorige weglijnen blijven in gebruik
                    log.warning("NWB ophalen mislukt: %s", e)
            # Na de NWB-weglijnen: de snelheden hangen aan hun wegvak-id.
            if state.network_loaded_at is not None and state.speed_limits_due():
                try:
                    await asyncio.to_thread(state.load_speed_limits)
                except Exception as e:  # noqa: BLE001 - zonder maximumsnelheden werkt de rest gewoon
                    log.warning("Maximumsnelheden ophalen mislukt: %s", e)
                    state.speed_limits_loaded_at = time.time() - settings.speed_limits_max_age_seconds + 3600
            if state.sections_due():
                try:
                    await asyncio.to_thread(state.load_sections)
                except Exception as e:  # noqa: BLE001 - zonder trajectcontroles werkt de rest gewoon
                    log.warning("Trajectcontroles ophalen mislukt: %s", e)
                    await asyncio.sleep(300 if not state.sections else 3600)
                    continue
            await asyncio.sleep(3600)

    async def keep_fresh() -> None:
        # Vóór de configuratietabel, zodat de eerste wegkoppeling meteen de NWB-weglijnen heeft. Zonder
        # werkt alles op de meetpunten; keep_sections probeert het dan na een uur opnieuw.
        try:
            await asyncio.to_thread(state.load_network)
        except Exception as e:  # noqa: BLE001
            log.warning("NWB ophalen mislukt: %s", e)
            state.network_loaded_at = time.time() - settings.network_max_age_seconds + 3600
        # Meteen erna de maximumsnelheden (aan de wegvak-id's); daarna wekelijks in keep_sections.
        try:
            await asyncio.to_thread(state.load_speed_limits)
        except Exception as e:  # noqa: BLE001
            log.warning("Maximumsnelheden ophalen mislukt: %s", e)
            state.speed_limits_loaded_at = time.time() - settings.speed_limits_max_age_seconds + 3600
        while state.snapshot.matcher is None:
            try:
                await asyncio.to_thread(state.load_location_table)
                break
            except Exception as e:  # noqa: BLE001 - doorgaan en het later opnieuw proberen
                state.last_error = f"Configuratietabel: {e}"
                log.warning(state.last_error)
                await asyncio.sleep(settings.rate_limit_seconds if isinstance(e, NdwRateLimited) else 60)
        backoff = 0.0
        while True:
            # Net na het publicatiemoment ophalen. Is een feed nog niet vernieuwd (304), dan alleen die
            # een paar keer kort daarna opnieuw. Bij een fout niet: dan pas bij het volgende moment.
            fresh = {"signals": False, "speeds": False}
            for attempt in range(settings.refresh_retries + 1):
                try:
                    signals_new, speeds_new = await asyncio.to_thread(
                        state.refresh, not fresh["signals"], not fresh["speeds"]
                    )
                    fresh["signals"] |= signals_new
                    fresh["speeds"] |= speeds_new
                    backoff = 0.0
                except NdwRateLimited as e:
                    # NDW blokkeert het hele IP-adres; elke aanvraag tijdens de blokkade verlengt hem.
                    backoff = min(
                        settings.rate_limit_max_seconds,
                        max(e.retry_after or 0.0, backoff * 2 or settings.rate_limit_seconds),
                    )
                    state.last_error = f"{e}; volgende poging over {backoff / 60:.0f} min"
                    log.warning("Verversen geweigerd: %s", state.last_error)
                    break
                except Exception as e:  # noqa: BLE001 - een mislukte ronde wist niets
                    state.last_error = str(e) or type(e).__name__
                    log.warning("Verversen mislukt: %s", state.last_error)
                    break
                if all(fresh.values()) or attempt == settings.refresh_retries:
                    break
                await asyncio.sleep(settings.refresh_retry_seconds)
            wait = seconds_until_next(time.time(), settings.refresh_seconds, settings.refresh_offset_seconds)
            if backoff:
                wait = (
                    seconds_until_next(
                        time.time() + backoff, settings.refresh_seconds, settings.refresh_offset_seconds
                    )
                    + backoff
                )
            await asyncio.sleep(wait)

    async def keep_situations() -> None:
        """Incidenten en werk in uitvoering, elke minuut; NDW publiceert `actueel_beeld` elke minuut."""
        while state.snapshot.matcher is None:
            await asyncio.sleep(5)
        while True:
            try:
                await asyncio.to_thread(state.refresh_situations)
            except Exception as e:  # noqa: BLE001 - zonder incidenten werkt de rest gewoon
                log.warning("Actueel beeld ophalen mislukt: %s", e)
            await asyncio.sleep(
                seconds_until_next(
                    time.time(), settings.refresh_seconds, settings.refresh_offset_seconds + 20
                )
            )

    async def keep_bridges() -> None:
        """Geplande brugopeningen, elke 5 minuten (de feed loopt een etmaal vooruit)."""
        while state.snapshot.matcher is None:
            await asyncio.sleep(5)
        while True:
            try:
                await asyncio.to_thread(state.refresh_bridges)
            except Exception as e:  # noqa: BLE001 - zonder bruggen werkt de rest gewoon
                log.warning("Brugopeningen ophalen mislukt: %s", e)
            await asyncio.sleep(300)

    async def keep_planned() -> None:
        """Geplande afsluitingen, elk uur (de feed is groot en verandert niet vaak)."""
        while state.snapshot.matcher is None:
            await asyncio.sleep(5)
        while True:
            try:
                await asyncio.to_thread(state.refresh_planned)
            except Exception as e:  # noqa: BLE001 - zonder planning werkt de rest gewoon
                log.warning("Geplande afsluitingen ophalen mislukt: %s", e)
            await asyncio.sleep(3600)

    @asynccontextmanager
    async def lifespan(_: FastAPI):
        if not logging.getLogger("vrijbaan").handlers and not logging.getLogger().handlers:
            logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s")
        # Elke aanvraag naar NDW loggen is ruis; de ronde zelf staat al in het log.
        logging.getLogger("httpx").setLevel(logging.WARNING)
        if not len(state.places):
            await asyncio.to_thread(state.load_places)
        tasks = (
            [
                asyncio.create_task(keep_fresh()),
                asyncio.create_task(keep_sections()),
                asyncio.create_task(keep_situations()),
                asyncio.create_task(keep_bridges()),
                asyncio.create_task(keep_planned()),
            ]
            if background
            else []
        )
        yield
        for task in tasks:
            task.cancel()
            with suppress(asyncio.CancelledError):
                await task

    app = FastAPI(title="Vrijbaan", lifespan=lifespan)
    app.add_middleware(
        CORSMiddleware,
        allow_origins=settings.cors_origins,
        allow_methods=["GET", "POST"],
        allow_headers=["Content-Type", "Authorization"],
    )
    app.state.feed = state
    feedback = FeedbackStore(settings.data_dir / FEEDBACK_FILE)
    notifier = FeedbackNotifier(settings.data_dir)
    app.state.notifier = notifier

    @app.get("/api/health")
    def health() -> dict[str, Any]:
        snap = state.snapshot
        return {
            "version": _version(),
            "ready": snap.ready,
            "updated_at": snap.updated_at,
            "age_seconds": _r(time.time() - snap.updated_at, 0) if snap.updated_at else None,
            # Hoe oud de gegevens zelf zijn, gerekend vanaf het moment dat NDW ze publiceerde.
            "signals_age_seconds": _age(snap.signals_published_at),
            "speeds_age_seconds": _age(snap.speeds_published_at),
            "location_table_size": len(snap.table),
            "signals": len(snap.signals),
            "measurements": len(snap.measurements),
            "places": len(state.places),
            "section_controls": len(state.sections),
            "road_lines": len(state.network),
            "incidents": len(snap.incidents),
            "bridges": len(state.bridges),
            "planned_closures": len(state.planned),
            "situations_age_seconds": _age(state.situations_published_at),
            "speed_limit_rules": len(state.speed_limits),
            "feedback": feedback.count(),
            "last_error": state.last_error,
            "last_refresh_seconds": _r(state.last_refresh_seconds, 2),
            "bytes_downloaded": state.client.bytes_downloaded,
        }

    @app.post("/api/feedback", status_code=201)
    def send_feedback(body: FeedbackIn) -> dict[str, str]:
        entry = body.model_dump()
        entry["text"] = entry["text"].strip()
        # De webapp heeft geen eigen versie: hij komt van deze server.
        entry["server_version"] = _version()
        try:
            entry_id = feedback.add(entry)
        except FeedbackFull:
            raise HTTPException(503, "feedback zit vol") from None
        except ValueError as e:
            raise HTTPException(413, str(e)) from None
        notifier.notify(entry)
        return {"id": entry_id}

    @app.get("/api/feedback")
    def read_feedback(
        since: float | None = None, authorization: Annotated[str | None, Header()] = None
    ) -> dict[str, Any]:
        # Zonder ingesteld token bestaat lezen niet; met een fout token ook niet (geen hint).
        if not token_matches(authorization, read_token(settings.data_dir)):
            raise HTTPException(404)
        return {"feedback": feedback.entries(since)}

    @app.get("/api/ahead")
    def ahead(
        lat: Annotated[float, Query(ge=-90, le=90)],
        lon: Annotated[float, Query(ge=-180, le=180)],
        bearing: Annotated[float | None, Query(ge=0, lt=360)] = None,
        lookahead: Annotated[float, Query(ge=1, le=50)] = 20.0,
        road: str | None = None,
        anchor_km: float | None = None,
        direction: Carriageway = Carriageway.UNKNOWN,
    ) -> dict[str, Any]:
        snap = state.snapshot
        base = {"updated_at": snap.updated_at}
        if not snap.ready or snap.matcher is None:
            return {**base, "status": "awaiting_data", "tracker": None}
        matched = snap.matcher.match(lat, lon, bearing, current_road=road if anchor_km is not None else None)
        if matched is None:
            # Ook naast de snelweg (een N-weg zonder meetlussen) kan je in een trajectcontrole rijden.
            here = state.section_index().find(lat, lon, bearing, None, lookahead)
            # De tracker blijft staan: na een tunnel, verbindingsboog of gat tussen twee meetpunten weet
            # je je rijrichting dan meteen weer. DirectionTracker begint opnieuw bij een andere weg of
            # een grote sprong.
            kept = (
                {"road": road, "anchor_km": _r(anchor_km), "direction": direction}
                if road and anchor_km is not None
                else None
            )
            return {**base, "status": "off_road", "tracker": kept, "section_controls": _sections(here)}

        # Het verloop van de hectometrering is de betrouwbaarste bron voor de rijrichting; kompas en
        # dichtstbijzijnde meetpunt zijn de terugval zolang je nog niet ver genoeg gereden hebt.
        tracker = DirectionTracker(
            road=road if anchor_km is not None else None,
            anchor_km=anchor_km or 0.0,
            direction=direction,
        )
        tracked = tracker.update(matched)
        position = matched.with_carriageway(tracked) if tracked != Carriageway.UNKNOWN else matched
        now = time.time()
        # De vertraging telt tegen het verkeersbord, nu: 's nachts 130 waar overdag 100 geldt.
        moment = datetime.now(AMSTERDAM)
        result = RoadAheadBuilder(lookahead_km=lookahead).build(
            position,
            snap.signals,
            snap.speeds,
            snap.incidents,
            limit_at=lambda km: state.speed_limits.at(position.road, position.carriageway, km, moment).kmh,
        )
        here = state.places.describe(position.road, position.kilometer, position.carriageway)
        legal = state.speed_limits.at(position.road, position.carriageway, position.kilometer)
        return {
            **base,
            "status": "on_road",
            "tracker": {
                "road": tracker.road,
                "anchor_km": _r(tracker.anchor_km),
                "direction": tracker.direction,
            },
            "position": {
                "road": position.road,
                "carriageway": position.carriageway.value,
                "km": _r(position.kilometer),
                "distance_to_road_m": _r(position.distance_to_road_meters, 0),
            },
            "place": {
                "towards": here.towards,
                "label": places_label(here.previous, here.next),
                "previous": _place(here.previous),
                "next": _place(here.next),
            },
            "direction_known": result.direction_known,
            "speed_here_kmh": _r(result.speed_here_kmh, 0),
            "lane_speeds_here": _lanes(result.lane_speeds_here),
            "sign_here_kmh": result.sign_here_kmh,
            # Wat het verkeersbord langs de weg zegt (RWS, per wegvak), met het tijdvak toegepast; een
            # matrixbord (`sign_here_kmh`) gaat voor.
            "legal_speed_kmh": legal.kmh,
            "legal_speed_note": legal.note,
            "lookahead_km": result.lookahead_km,
            "profile": [
                {
                    "from_km": _r(b.from_km),
                    "to_km": _r(b.to_km),
                    "average_speed_kmh": _r(b.average_speed_kmh, 0),
                }
                for b in result.profile
            ],
            # Elk meetpunt los: de app maakt er blokken per kleur van. "profile" blijft voor oudere apps.
            "speed_points": [{"km": _r(d, 2), "kmh": _r(v, 0)} for d, v in result.points],
            "items": [_item(result, i) for i in result.items],
            # Los van items, zodat een oudere app (die "type" strikt leest) het antwoord blijft lezen.
            "incidents": [_incident(result, i) for i in result.incidents],
            # Bruggen op jouw weg die nu open zijn of binnen een half uur opengaan (NDW-planning).
            "bridges": [
                _bridge(b, state.places, position.road)
                for b in bridges_ahead(state.bridges, position, lookahead, now)
            ],
            # Afsluitingen uit de planning van Rijkswaterstaat die nu gelden of binnen drie uur beginnen.
            "planned": [
                _planned_ahead(p, now) for p in planned_ahead(state.planned, position, lookahead, now)
            ],
            # Extra reistijd over alle files en langzame stukken binnen lookahead.
            "delay_minutes": _r(result.delay_minutes, 1),
            # Los van items, zodat een app die dit nog niet kent het antwoord gewoon kan lezen.
            "section_controls": _sections(
                state.section_index().find(lat, lon, bearing, position, lookahead), result
            ),
        }

    @app.get("/api/overview")
    def overview(road: str | None = None) -> dict[str, Any]:
        snap = state.snapshot
        wanted = road.strip().upper() if road and road.strip() else None
        closures = [c for c in snap.closures if wanted is None or (c.location.road or "").upper() == wanted]
        jams = [j for j in snap.jams if wanted is None or j.road.upper() == wanted]
        places = state.places
        now = time.time()
        return {
            "updated_at": snap.updated_at,
            "jams": [
                {
                    "road": j.jam.road,
                    "carriageway": j.jam.carriageway.value,
                    "km_from": _r(j.jam.km_from),
                    "km_to": _r(j.jam.km_to),
                    "length_km": _r(j.jam.length_km),
                    "average_speed_kmh": _r(j.jam.average_speed_kmh, 0),
                    "min_speed_kmh": _r(j.jam.min_speed_kmh, 0),
                    "towards": places.describe(
                        j.jam.road, (j.jam.km_from + j.jam.km_to) / 2, j.jam.carriageway
                    ).towards,
                    "label": places_label(
                        *places.between(j.jam.road, j.jam.km_from, j.jam.km_to, j.jam.carriageway)
                    ),
                    "closures": [_closure(c, places) for c in j.closures_ahead],
                }
                for j in _correlator.correlate(jams, closures)
            ],
            "closures": [_closure(c, places) for c in closures],
            # Rijkswegen die nu dicht zijn of binnen een etmaal dichtgaan, volgens de planning.
            "planned": [
                _planned(c, places, now)
                for c in sorted(state.planned, key=lambda c: (c.start or 0, c.road, c.km_low))
                if (wanted is None or c.road.upper() == wanted) and c.within(now, OVERVIEW_HORIZON_SECONDS)
            ],
        }

    @app.get("/api/section_controls")
    def section_controls() -> JSONResponse:
        """Alle trajectcontroles als GeoJSON, één lijn per sectie en rijrichting (bijv. voor Kepler.gl)."""
        features = [
            {
                "type": "Feature",
                "id": s.osm_id,
                # GeoJSON is lengtegraad eerst.
                "geometry": {"type": "LineString", "coordinates": [[lon, lat] for lat, lon in s.points]},
                "properties": {
                    "name": s.name,
                    "road": s.road,
                    "max_speed_kmh": s.max_speed_kmh,
                    "max_speed_conditional": s.max_speed_conditional,
                    "length_km": _r(s.length_km, 3),
                    "osm_id": s.osm_id,
                    "osm_url": f"https://www.openstreetmap.org/relation/{s.osm_id}",
                },
            }
            for s in state.sections
        ]
        return JSONResponse(
            {
                "type": "FeatureCollection",
                "attribution": f"{ATTRIBUTION}, ODbL",
                "loaded_at": state.sections_loaded_at,
                "features": features,
            },
            media_type="application/geo+json",
            headers={"Content-Disposition": 'inline; filename="trajectcontroles.geojson"'},
        )

    @app.get("/api/route")
    def route(
        road: str,
        carriageway: Carriageway,
        from_km: float,
        to_km: float,
    ) -> dict[str, Any]:
        """Meetpuntcoördinaten langs een weg, in rijrichting: een echte route voor de ritsimulatie.

        Alleen de snelweglussen (MONIBAS) van één rijbaan; die liggen op de hoofdrijbaan en delen hun
        kilometrering, zodat de route niet heen en weer springt.
        """
        low, high = min(from_km, to_km), max(from_km, to_km)
        points = sorted(
            (
                s
                for s in state.snapshot.table.positioned
                if s.road.upper() == road.strip().upper()
                and s.carriageway == carriageway
                and "MONIBAS" in s.site_id
                and low <= s.kilometer <= high
            ),
            key=lambda s: s.kilometer,
            reverse=from_km > to_km,
        )
        return {"points": [{"km": _r(s.kilometer), "lat": s.latitude, "lon": s.longitude} for s in points]}

    web_dir = settings.web_dir
    if web_dir.is_dir():
        # De gebouwde webapp; alles wat geen /api is, valt terug op index.html (één pagina).
        app.mount("/", StaticFiles(directory=web_dir, html=True), name="web")

    return app


app = create_app()
