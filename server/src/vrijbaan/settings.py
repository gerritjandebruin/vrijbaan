"""Instellingen via omgevingsvariabelen, met standaarden die in de repo meteen werken."""

from __future__ import annotations

import os
from dataclasses import dataclass, field
from pathlib import Path

_SERVER_DIR = Path(__file__).resolve().parents[2]

#: Het plaatsnamenbestand van de Android-app; app en server delen het.
DEFAULT_PLACES_FILE = _SERVER_DIR.parent / "app" / "src" / "main" / "assets" / "vild_places.csv"


def _origins() -> list[str]:
    raw = os.environ.get("VRIJBAAN_CORS_ORIGINS", "*")
    return [o.strip() for o in raw.split(",") if o.strip()]


@dataclass(frozen=True)
class Settings:
    #: Waar de configuratietabel (measurement.xml.gz, ~10 MB) wordt bewaard tussen herstarts.
    data_dir: Path = field(
        default_factory=lambda: Path(os.environ.get("VRIJBAAN_DATA_DIR", _SERVER_DIR / "data"))
    )
    places_file: Path = field(
        default_factory=lambda: Path(os.environ.get("VRIJBAAN_PLACES_FILE", DEFAULT_PLACES_FILE))
    )
    #: Hoe vaak de borden en snelheden worden ververst; NDW publiceert elke minuut.
    refresh_seconds: float = field(
        default_factory=lambda: float(os.environ.get("VRIJBAAN_REFRESH_SECONDS", "60"))
    )
    #: Hoeveel seconden na de hele minuut er wordt opgehaald; NDW publiceert rond :10.
    refresh_offset_seconds: float = field(
        default_factory=lambda: float(os.environ.get("VRIJBAAN_REFRESH_OFFSET_SECONDS", "13"))
    )
    #: Was er nog niets nieuws (304), dan zo vaak opnieuw proberen, elke `refresh_retry_seconds`.
    refresh_retries: int = 6
    refresh_retry_seconds: float = 5.0
    #: Weigert NDW (429/503) zonder Retry-After, dan zo lang wachten, bij elke volgende weigering het
    #: dubbele, tot hooguit `rate_limit_max_seconds`.
    rate_limit_seconds: float = 300.0
    rate_limit_max_seconds: float = 3600.0
    #: De gebouwde webapp (`npm run build` in web/); de server serveert hem op / als hij bestaat.
    web_dir: Path = field(
        default_factory=lambda: Path(os.environ.get("VRIJBAAN_WEB_DIR", _SERVER_DIR.parent / "web" / "dist"))
    )
    #: Hoe oud de configuratietabel mag worden voordat hij opnieuw gedownload wordt.
    location_table_max_age_seconds: float = 7 * 24 * 3600
    #: Hoe oud de trajectcontroles uit OpenStreetMap mogen worden voordat ze opnieuw worden opgehaald.
    sections_max_age_seconds: float = 7 * 24 * 3600
    #: Hoe oud de weglijnen uit het NWB mogen worden; RWS werkt het NWB maandelijks bij.
    network_max_age_seconds: float = 7 * 24 * 3600
    #: Hoe oud de maximumsnelheden van RWS mogen worden; RWS werkt ze maandelijks bij.
    speed_limits_max_age_seconds: float = 7 * 24 * 3600
    cors_origins: list[str] = field(default_factory=_origins)
