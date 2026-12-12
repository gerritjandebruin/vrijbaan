"""Feedback uit de app en de webapp: een opmerking, waar je reed en wat de app op dat moment toonde.

Elke melding is één regel in `feedback.jsonl` in de datamap. Iedereen kan melden (de server is
openbaar), dus met grenzen: hooguit `MAX_TEXT` tekens, het laatste antwoord alleen als de regel
onder `MAX_ENTRY_BYTES` blijft, en niets meer zodra het bestand `MAX_FILE_BYTES` is. Lezen kan alleen
met het token uit de add-onoptie `feedback_token` (of `VRIJBAAN_FEEDBACK_TOKEN`); zonder token is
lezen uit.
"""

from __future__ import annotations

import json
import os
import secrets
import threading
import time
import uuid
from pathlib import Path
from typing import Any

FEEDBACK_FILE = "feedback.jsonl"
MAX_TEXT = 1000
MAX_ENTRY_BYTES = 64 * 1024
MAX_FILE_BYTES = 20 * 1024 * 1024


class FeedbackFull(Exception):
    """Het bestand zit aan zijn grens; er komt niets meer bij tot iemand het leegmaakt."""


class FeedbackStore:
    def __init__(self, path: Path):
        self.path = path
        self._lock = threading.Lock()
        self._count: int | None = None

    def add(self, entry: dict[str, Any], now: float | None = None) -> str:
        entry = {"id": uuid.uuid4().hex[:12], "received_at": round(now or time.time(), 1), **entry}
        line = json.dumps(entry, ensure_ascii=False, separators=(",", ":"))
        if len(line.encode()) > MAX_ENTRY_BYTES and entry.get("ahead") is not None:
            entry = {**entry, "ahead": None, "ahead_dropped": True}
            line = json.dumps(entry, ensure_ascii=False, separators=(",", ":"))
        if len(line.encode()) > MAX_ENTRY_BYTES:
            raise ValueError("melding te groot")
        with self._lock:
            size = self.path.stat().st_size if self.path.exists() else 0
            if size + len(line) > MAX_FILE_BYTES:
                raise FeedbackFull
            self.path.parent.mkdir(parents=True, exist_ok=True)
            with self.path.open("a", encoding="utf-8", newline="\n") as f:
                f.write(line + "\n")
            if self._count is not None:
                self._count += 1
        return entry["id"]

    def entries(self, since: float | None = None) -> list[dict[str, Any]]:
        if not self.path.exists():
            return []
        result = []
        for line in self.path.read_text("utf-8").splitlines():
            try:
                entry = json.loads(line)
            except json.JSONDecodeError:
                continue
            if since is None or entry.get("received_at", 0) > since:
                result.append(entry)
        return result

    def count(self) -> int:
        if self._count is None:
            self._count = len(self.entries())
        return self._count


def read_token(data_dir: Path) -> str | None:
    """Het leestoken: de omgeving, anders de add-onoptie die Home Assistant in options.json zet."""
    if token := os.environ.get("VRIJBAAN_FEEDBACK_TOKEN"):
        return token
    try:
        options = json.loads((data_dir / "options.json").read_text("utf-8"))
    except (OSError, ValueError):
        return None
    token = options.get("feedback_token") if isinstance(options, dict) else None
    return token if isinstance(token, str) and len(token) >= 16 else None


def token_matches(header: str | None, token: str | None) -> bool:
    if not token or not header or not header.startswith("Bearer "):
        return False
    return secrets.compare_digest(header.removeprefix("Bearer ").strip(), token)
