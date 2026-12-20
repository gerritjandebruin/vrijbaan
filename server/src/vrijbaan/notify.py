"""Een pushbericht via Home Assistant zodra er nieuwe feedback binnenkomt.

Als add-on mag de server Home Assistant aanroepen (`homeassistant_api: true`): de Supervisor zet dan
`SUPERVISOR_TOKEN` en is bereikbaar op `http://supervisor/core/api`. De optie `feedback_notify` (of
`VRIJBAAN_FEEDBACK_NOTIFY`) noemt de notify-actie, zoals `mobile_app_fairphone_6_gj`; leeg zet de
melding uit.

De server is openbaar, dus iedereen kan feedback sturen. Daarom hooguit één pushbericht per
`MIN_INTERVAL` seconden: wat daartussen binnenkomt, gaat samen in één bericht aan het eind van die
periode. Het versturen gebeurt in een eigen draad; een mislukte melding raakt de feedback zelf niet.
"""

from __future__ import annotations

import json
import logging
import os
import threading
import time
from collections.abc import Callable
from pathlib import Path
from typing import Any

import httpx

log = logging.getLogger(__name__)

MIN_INTERVAL = 60.0
MAX_MESSAGE = 300
HA_API = "http://supervisor/core/api"

CATEGORIES = {
    "sign": "bord",
    "jam": "file",
    "position": "positie",
    "alert": "waarschuwing",
    "other": "anders",
    "mark": "markering",
}


def read_notify_service(data_dir: Path) -> str | None:
    """De notify-actie zonder `notify.`: de omgeving, anders de add-onoptie `feedback_notify`."""
    service = os.environ.get("VRIJBAAN_FEEDBACK_NOTIFY")
    if not service:
        try:
            options = json.loads((data_dir / "options.json").read_text("utf-8"))
        except (OSError, ValueError):
            return None
        service = options.get("feedback_notify") if isinstance(options, dict) else None
    if not isinstance(service, str):
        return None
    service = service.strip().removeprefix("notify.")
    # Alleen een naam: niets dat het pad van de aanroep kan veranderen.
    return service if service and all(c.isalnum() or c == "_" for c in service) else None


def where(entry: dict[str, Any]) -> str | None:
    position = (entry.get("ahead") or {}).get("position") or {}
    if position.get("road") and isinstance(position.get("km"), int | float):
        side = {"R": " Re", "L": " Li"}.get(position.get("carriageway"), "")
        return f"{position['road']} km {position['km']:.1f}{side}"
    return None


def describe(entry: dict[str, Any]) -> str:
    """Eén regel: categorie, plek, tekst en wie het stuurde."""
    parts = []
    if category := CATEGORIES.get(entry.get("category") or ""):
        parts.append(f"[{category}]")
    if place := where(entry):
        parts.append(place)
    head = " ".join(parts)
    text = (entry.get("text") or "").strip()
    sender = f"({entry.get('client', '?')} {entry.get('version') or ''}".rstrip() + ")"
    message = ": ".join(p for p in (head, text) if p) or "melding zonder tekst"
    message = f"{message} {sender}"
    return message if len(message) <= MAX_MESSAGE else message[: MAX_MESSAGE - 1] + "…"


class FeedbackNotifier:
    def __init__(
        self,
        data_dir: Path,
        *,
        send: Callable[[str, dict[str, Any]], None] | None = None,
        clock: Callable[[], float] = time.monotonic,
        min_interval: float = MIN_INTERVAL,
    ):
        self.data_dir = data_dir
        self._send = send or _send_to_home_assistant
        self._clock = clock
        self.min_interval = min_interval
        self._lock = threading.Lock()
        self._last_sent: float | None = None
        self._pending: list[dict[str, Any]] = []
        self._timer: threading.Timer | None = None

    def notify(self, entry: dict[str, Any]) -> None:
        service = read_notify_service(self.data_dir)
        if not service:
            return
        with self._lock:
            if self._timer is not None:
                self._pending.append(entry)
                return
            wait = 0.0 if self._last_sent is None else self._last_sent + self.min_interval - self._clock()
            if wait > 0:
                self._pending.append(entry)
                self._timer = threading.Timer(wait, self._flush)
                self._timer.daemon = True
                self._timer.start()
                return
            self._last_sent = self._clock()
        self._dispatch(service, [entry])

    def _flush(self) -> None:
        with self._lock:
            entries, self._pending, self._timer = self._pending, [], None
            self._last_sent = self._clock()
        service = read_notify_service(self.data_dir)
        if service and entries:
            self._dispatch(service, entries)

    def _dispatch(self, service: str, entries: list[dict[str, Any]]) -> None:
        if len(entries) == 1:
            payload = {"title": "Vrijbaan: nieuwe feedback", "message": describe(entries[0])}
        else:
            lines = [describe(e) for e in entries[-3:]]
            more = len(entries) - len(lines)
            if more:
                lines.append(f"en nog {more}")
            payload = {"title": f"Vrijbaan: {len(entries)} nieuwe meldingen", "message": "\n".join(lines)}
        payload["data"] = {"group": "vrijbaan-feedback"}
        threading.Thread(target=self._safe_send, args=(service, payload), daemon=True).start()

    def _safe_send(self, service: str, payload: dict[str, Any]) -> None:
        try:
            self._send(service, payload)
        except Exception as e:  # noqa: BLE001 - de feedback staat al op schijf
            log.warning("Pushbericht voor feedback mislukt: %s", e)

    def close(self) -> None:
        with self._lock:
            if self._timer is not None:
                self._timer.cancel()
                self._timer = None


def _send_to_home_assistant(service: str, payload: dict[str, Any]) -> None:
    token = os.environ.get("SUPERVISOR_TOKEN")
    if not token:
        raise RuntimeError("geen SUPERVISOR_TOKEN (staat homeassistant_api aan in de add-on?)")
    base = os.environ.get("VRIJBAAN_HA_API", HA_API).rstrip("/")
    response = httpx.post(
        f"{base}/services/notify/{service}",
        json=payload,
        headers={"Authorization": f"Bearer {token}"},
        timeout=10,
    )
    response.raise_for_status()
