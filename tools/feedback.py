# /// script
# requires-python = ">=3.12"
# dependencies = ["websockets>=13"]
# ///
"""Feedback uit de app en de webapp lezen, of het leestoken instellen.

    uv run tools/feedback.py                   # alle meldingen, nieuwste onderaan
    uv run tools/feedback.py --dagen 7         # alleen de laatste week
    uv run tools/feedback.py --json            # ruw, met het laatste antwoord van de server erbij
    uv run tools/feedback.py --token-instellen # eenmalig: nieuw token in de add-on, add-on herstarten
    uv run tools/feedback.py --melding mobile_app_fairphone_6_gj  # pushbericht bij nieuwe feedback
    uv run tools/feedback.py --melding ""      # pushbericht weer uit

Het leestoken staat alleen in de optie `feedback_token` van de add-on; dit script haalt het daar op
met het Home Assistant-token (`HA_TOKEN` of `HA_TOKEN_FILE`, zoals bij release.py). Geen van beide
wordt getoond.
"""

from __future__ import annotations

import argparse
import asyncio
import json
import secrets
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from release import ADDON, PUBLIC_URL, fail, ha_token, supervisor  # noqa: E402

CATEGORIES = {
    "sign": "bord",
    "jam": "file",
    "position": "positie",
    "alert": "waarschuwing",
    "other": "anders",
    "mark": "markering",
}


async def addon_options(token: str) -> dict:
    (reply,) = await supervisor(token, (f"/addons/{ADDON}/info", "get"))
    if not reply.get("success"):
        fail(f"add-on niet gevonden: {reply.get('error')}")
    return reply["result"].get("options") or {}


async def set_token(token: str) -> None:
    options = await addon_options(token)
    options["feedback_token"] = secrets.token_urlsafe(32)
    (reply,) = await supervisor(token, (f"/addons/{ADDON}/options", "post", {"options": options}))
    if not reply.get("success"):
        fail(f"optie zetten mislukt: {reply.get('error')} (kent deze add-onversie feedback_token al?)")
    await supervisor(token, (f"/addons/{ADDON}/restart", "post"))
    print("Nieuw leestoken staat in de add-on; de add-on herstart.")


async def set_notify(token: str, service: str) -> None:
    options = await addon_options(token)
    options["feedback_notify"] = service.strip().removeprefix("notify.")
    (reply,) = await supervisor(token, (f"/addons/{ADDON}/options", "post", {"options": options}))
    if not reply.get("success"):
        fail(f"optie zetten mislukt: {reply.get('error')} (kent deze add-onversie feedback_notify al?)")
    await supervisor(token, (f"/addons/{ADDON}/restart", "post"))
    if options["feedback_notify"]:
        service = options["feedback_notify"]
        print(f"Nieuwe feedback geeft nu een pushbericht via notify.{service}; de add-on herstart.")
    else:
        print("Pushbericht bij feedback staat uit; de add-on herstart.")


def fetch(read_token: str, since: float | None) -> list[dict]:
    url = f"{PUBLIC_URL}/api/feedback" + (f"?since={since}" if since else "")
    request = urllib.request.Request(url, headers={"Authorization": f"Bearer {read_token}"})
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            return json.load(response)["feedback"]
    except urllib.error.HTTPError as e:
        if e.code == 404:
            fail("de server geeft geen feedback: geen of een ander token (draai --token-instellen)")
        raise


def where(entry: dict) -> str:
    position = (entry.get("ahead") or {}).get("position") or {}
    if position.get("road"):
        side = {"R": " Re", "L": " Li"}.get(position.get("carriageway"), "")
        return f"{position['road']} km {position['km']:.1f}{side}"
    if entry.get("lat") is not None:
        return f"{entry['lat']:.5f},{entry['lon']:.5f}"
    return "geen positie"


def show(entry: dict) -> None:
    moment = datetime.fromtimestamp(entry["received_at"]).strftime("%Y-%m-%d %H:%M")
    category = CATEGORIES.get(entry.get("category"), "")
    head = f"{moment}  {entry.get('client', '?')} {entry.get('version') or ''}".rstrip()
    print(f"{head}  {where(entry)}" + (f"  [{category}]" if category else ""))
    if entry.get("text"):
        print(f"    {entry['text']}")


def main() -> None:
    parser = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter
    )
    parser.add_argument("--dagen", type=float, help="alleen de laatste zoveel dagen")
    parser.add_argument("--json", action="store_true", help="ruwe meldingen als JSON Lines")
    parser.add_argument("--token-instellen", action="store_true", help="nieuw leestoken in de add-on zetten")
    parser.add_argument(
        "--melding",
        metavar="NOTIFY_ACTIE",
        help="pushbericht bij nieuwe feedback via deze notify-actie (leeg: uit)",
    )
    args = parser.parse_args()

    token = ha_token()
    if args.token_instellen:
        asyncio.run(set_token(token))
        return
    if args.melding is not None:
        asyncio.run(set_notify(token, args.melding))
        return
    read_token = (asyncio.run(addon_options(token))).get("feedback_token")
    if not read_token:
        fail("de add-on heeft nog geen feedback_token; draai eerst --token-instellen")
    since = time.time() - args.dagen * 86400 if args.dagen else None
    entries = fetch(read_token, since)
    for entry in entries:
        if args.json:
            print(json.dumps(entry, ensure_ascii=False))
        else:
            show(entry)
    if not args.json:
        print(f"\n{len(entries)} melding(en)")


if __name__ == "__main__":
    main()
