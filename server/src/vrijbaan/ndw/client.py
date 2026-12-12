"""HTTP-client voor de open-databestanden van NDW (https://opendata.ndw.nu, gzip-XML, geen authenticatie).

Voor herhaald ophalen zijn er voorwaardelijke aanvragen: met `If-None-Match` / `If-Modified-Since`
antwoordt de server 304 als er niets veranderd is, en dan wordt er niets gedownload of geparseerd.
"""

from __future__ import annotations

import email.utils
import gzip
import io
import os
import threading
import time
from collections.abc import Callable
from dataclasses import dataclass
from pathlib import Path
from typing import IO, TypeVar

import httpx

from ..model import LocationTable, MatrixSignal, SpeedMeasurement
from .measurement import parse_location_table
from .msi import parse_matrix_signals
from .situations import Situation, parse_situations
from .trafficspeed import parse_speed_measurements

BASE_URL = "https://opendata.ndw.nu"
MATRIX_SIGNALS = f"{BASE_URL}/Matrixsignaalinformatie.xml.gz"
TRAFFIC_SPEED = f"{BASE_URL}/trafficspeed.xml.gz"
MEASUREMENT_SITES = f"{BASE_URL}/measurement.xml.gz"
#: Incidenten, werk in uitvoering en maatregelen (DATEX II 3), elke minuut ververst.
SITUATIONS = f"{BASE_URL}/actueel_beeld.xml.gz"
#: Geplande brugopeningen, ongeveer een etmaal vooruit.
BRIDGE_OPENINGS = f"{BASE_URL}/planningsfeed_brugopeningen.xml.gz"
PLANNED_WORKS = f"{BASE_URL}/planningsfeed_wegwerkzaamheden_en_evenementen.xml.gz"

T = TypeVar("T")


class NdwError(Exception):
    pass


class NdwRateLimited(NdwError):
    """NDW weigert (429/503): eerst een tijd niets meer vragen. `retry_after` uit de header, als die er is."""

    def __init__(self, message: str, retry_after: float | None = None):
        super().__init__(message)
        self.retry_after = retry_after


def _retry_after(value: str | None) -> float | None:
    if not value:
        return None
    if value.strip().isdigit():
        return float(value.strip())
    moment = _epoch(value)
    return None if moment is None else max(0.0, moment - time.time())


def _raise_for(response: httpx.Response, url: str) -> None:
    if response.status_code in (429, 503):
        raise NdwRateLimited(
            f"NDW-feed gaf HTTP {response.status_code} voor {url}",
            _retry_after(response.headers.get("Retry-After")),
        )
    raise NdwError(f"NDW-feed gaf HTTP {response.status_code} voor {url}")


class ConditionalCache:
    """Onthoudt per URL de validatie-headers van de vorige respons. Thread-safe."""

    def __init__(self) -> None:
        self._by_url: dict[str, tuple[str | None, str | None]] = {}
        self._lock = threading.Lock()

    def request_headers(self, url: str) -> dict[str, str]:
        with self._lock:
            validators = self._by_url.get(url)
        if validators is None:
            return {}
        etag, last_modified = validators
        headers = {}
        if etag is not None:
            headers["If-None-Match"] = etag
        if last_modified is not None:
            headers["If-Modified-Since"] = last_modified
        return headers

    def remember(self, url: str, etag: str | None, last_modified: str | None) -> None:
        """Zonder validators is elke volgende aanvraag toch onvoorwaardelijk; dan vergeten we de URL."""
        with self._lock:
            if etag is None and last_modified is None:
                self._by_url.pop(url, None)
            else:
                self._by_url[url] = (etag, last_modified)

    def knows(self, url: str) -> bool:
        with self._lock:
            return url in self._by_url

    def clear(self) -> None:
        with self._lock:
            self._by_url.clear()


@dataclass(frozen=True)
class FeedResult[T]:
    """Uitkomst van een voorwaardelijke aanvraag; `value` is None bij 304 (niets nieuws)."""

    value: T | None
    bytes: int = 0
    #: Wanneer NDW deze versie publiceerde (Last-Modified), als epoch-seconden.
    published_at: float | None = None

    @property
    def modified(self) -> bool:
        return self.value is not None


NOT_MODIFIED: FeedResult = FeedResult(None)


def _epoch(http_date: str | None) -> float | None:
    if not http_date:
        return None
    try:
        return email.utils.parsedate_to_datetime(http_date).timestamp()
    except (TypeError, ValueError):
        return None


def _decompressed(url: str, raw: IO[bytes]) -> IO[bytes]:
    return gzip.GzipFile(fileobj=raw) if url.endswith(".gz") else raw


class NdwClient:
    def __init__(self, timeout: float = 60.0, http: httpx.Client | None = None):
        # De feeds zijn zelf al gzip; transfercompressie erbovenop levert niets.
        self._http = http or httpx.Client(
            timeout=httpx.Timeout(timeout, connect=15.0),
            headers={"Accept-Encoding": "identity", "User-Agent": "vrijbaan-server"},
            follow_redirects=True,
        )
        self.conditional_cache = ConditionalCache()
        self._bytes = 0
        self._lock = threading.Lock()

    @property
    def bytes_downloaded(self) -> int:
        return self._bytes

    def _count(self, n: int) -> None:
        with self._lock:
            self._bytes += n

    def fetch_if_changed(self, url: str, parse: Callable[[IO[bytes]], T]) -> FeedResult[T]:
        response = self._http.get(url, headers=self.conditional_cache.request_headers(url))
        if response.status_code == 304:
            return NOT_MODIFIED
        if not response.is_success:
            _raise_for(response, url)
        content = response.content
        self._count(len(content))
        value = parse(_decompressed(url, io.BytesIO(content)))
        # Pas na een geslaagde parse onthouden, anders blijft een kapotte versie met 304 hangen.
        last_modified = response.headers.get("Last-Modified")
        self.conditional_cache.remember(url, response.headers.get("ETag"), last_modified)
        return FeedResult(value, len(content), _epoch(last_modified))

    def fetch_matrix_signals_if_changed(self, url: str = MATRIX_SIGNALS) -> FeedResult[list[MatrixSignal]]:
        return self.fetch_if_changed(url, parse_matrix_signals)

    def fetch_speed_measurements_if_changed(
        self, url: str = TRAFFIC_SPEED
    ) -> FeedResult[list[SpeedMeasurement]]:
        return self.fetch_if_changed(url, parse_speed_measurements)

    def fetch_situations_if_changed(self, url: str = SITUATIONS) -> FeedResult[list[Situation]]:
        return self.fetch_if_changed(url, parse_situations)

    def fetch_bridge_openings_if_changed(self, url: str = BRIDGE_OPENINGS) -> FeedResult[list[Situation]]:
        return self.fetch_if_changed(url, parse_situations)

    def fetch_planned_if_changed(self, url: str = PLANNED_WORKS) -> FeedResult[list[Situation]]:
        from ..planned import parse_planned

        return self.fetch_if_changed(url, parse_planned)

    def download(self, url: str, target: Path) -> None:
        """Slaat `url` ongewijzigd (dus nog gecomprimeerd) op; vervangt `target` pas na succes."""
        target.parent.mkdir(parents=True, exist_ok=True)
        partial = target.with_name(target.name + ".part")
        with self._http.stream("GET", url) as response:
            if not response.is_success:
                _raise_for(response, url)
            with partial.open("wb") as fh:
                for chunk in response.iter_raw():
                    fh.write(chunk)
                    self._count(len(chunk))
        os.replace(partial, target)

    def fetch_location_table(
        self, cache_file: Path, max_age_seconds: float = 7 * 24 * 3600, url: str = MEASUREMENT_SITES
    ) -> LocationTable:
        """De configuratietabel (tientallen MB uitgepakt, wijzigt zelden) met een kopie op schijf.

        Is de kopie jonger dan `max_age_seconds`, dan wordt alleen die gelezen. Mislukt een download,
        dan geldt de oude kopie: verouderd is beter dan geen locaties.
        """
        stale = not cache_file.exists() or time.time() - cache_file.stat().st_mtime > max_age_seconds
        if stale:
            try:
                self.download(url, cache_file)
            except Exception:
                if not cache_file.exists():
                    raise
        with cache_file.open("rb") as fh:
            return parse_location_table(_decompressed(url, fh))

    def close(self) -> None:
        self._http.close()
