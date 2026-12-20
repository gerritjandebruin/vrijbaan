# /// script
# requires-python = ">=3.12"
# dependencies = ["websockets>=13"]
# ///
"""Een nieuwe versie van Vrijbaan uitrollen, van tag tot draaiende add-on en app op de telefoon.

    uv run tools/release.py "Wat er verandert (Engels, voor de CHANGELOG van de add-on)"

Stappen, elk alleen als de vorige lukte:

1. controleren: op `main`, niets ongecommit, gelijk met GitHub;
2. versie ophogen (patch, of `--version 0.2.0`) in `server/pyproject.toml`, `uv lock`, committen,
   een geannoteerde tag `vX.Y.Z` zetten met de beschrijving als tekst, en pushen;
3. wachten tot de workflow `server-image.yml` klaar is: die bouwt het image en zet daarna zelf de
   versie en de CHANGELOG van de add-on in ha-apps (job "addon", met de tekst van de tag);
4. in Home Assistant: de add-onwinkel verversen (zo nodig de Supervisor herstarten, die pikt een nieuwe
   versie anders soms niet op), de add-on bijwerken en de Supervisor-integratie herladen, zodat Home
   Assistant geen update meer aanbiedt die er niet is;
5. wachten tot `/api/health` de nieuwe versie meldt;
6. met `--apk`: wachten op de Android-build van de releasecommit (de app krijgt hetzelfde versienummer
   als de server) en die APK uit de pre-release `app-laatste` op de telefoon zetten (adb).

Het Home Assistant-token (long-lived, beheerder) komt uit `HA_TOKEN`, of uit het bestand in
`HA_TOKEN_FILE`; het wordt nergens getoond. Nodig: git, gh (ingelogd), uv, en voor `--apk` adb.
"""

from __future__ import annotations

import argparse
import asyncio
import contextlib
import json
import os
import re
import subprocess
import sys
import time
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
HA_URL = os.environ.get("HA_URL", "https://ha-ne.debruinhoegee.nl")
PUBLIC_URL = os.environ.get("VRIJBAAN_URL", "https://vrijbaan.debruinhoegee.nl")
ADDON = "e4235102_vrijbaan"
#: Bestanden die het script schrijft houden Unix-regeleinden, ook op Windows.
LF = "\n"
REPOSITORY = "e4235102"


def step(text: str) -> None:
    print(f"\n== {text}", flush=True)


def run(*args: str, cwd: Path = ROOT, capture: bool = False) -> str:
    result = subprocess.run(args, cwd=cwd, check=True, text=True, capture_output=capture, encoding="utf-8")
    return (result.stdout or "").strip()


def fail(text: str) -> None:
    print(f"\nGestopt: {text}", file=sys.stderr)
    sys.exit(1)


# -- versie en tag -------------------------------------------------------------------------------------


def current_version() -> str:
    text = (ROOT / "server" / "pyproject.toml").read_text("utf-8")
    match = re.search(r'^version = "(\d+)\.(\d+)\.(\d+)"', text, re.MULTILINE)
    if not match:
        fail("geen versie in server/pyproject.toml")
    return ".".join(match.groups())


def latest_tag() -> str:
    tags = run("git", "tag", "--list", "v*", "--sort=-v:refname", capture=True).splitlines()
    return tags[0].removeprefix("v") if tags else "0.0.0"


def bump(version: str) -> str:
    major, minor, patch = (int(p) for p in version.split("."))
    return f"{major}.{minor}.{patch + 1}"


def check_clean() -> None:
    if run("git", "branch", "--show-current", capture=True) != "main":
        fail("niet op main")
    if run("git", "status", "--porcelain", capture=True):
        fail("er staan ongecommitte wijzigingen")
    run("git", "fetch", "-q", "origin")
    if run("git", "rev-parse", "HEAD", capture=True) != run("git", "rev-parse", "origin/main", capture=True):
        fail("main loopt niet gelijk met origin/main; eerst pullen of pushen")


def tag_release(version: str, change: str) -> None:
    pyproject = ROOT / "server" / "pyproject.toml"
    text = pyproject.read_text("utf-8")
    new = re.sub(r'^version = ".*"', f'version = "{version}"', text, count=1, flags=re.MULTILINE)
    pyproject.write_text(new, "utf-8", newline=LF)
    run("uv", "lock", "-q", cwd=ROOT / "server")
    run("git", "add", "server/pyproject.toml", "server/uv.lock")
    run("git", "commit", "-q", "-m", f"Versie {version}")
    run("git", "tag", "-a", f"v{version}", "-m", change)
    run("git", "push", "-q", "origin", "main", f"v{version}")


def wait_for_image(version: str) -> None:
    tag = f"v{version}"
    for _ in range(60):
        runs = json.loads(
            run(
                "gh",
                "run",
                "list",
                "--workflow",
                "server-image.yml",
                "--limit",
                "10",
                "--json",
                "databaseId,headBranch",
                capture=True,
            )
        )
        ids = [r["databaseId"] for r in runs if r["headBranch"] == tag]
        if ids:
            break
        time.sleep(5)
    else:
        fail(f"geen workflowrun voor {tag} gevonden")
    print(f"workflow {ids[0]} ...", flush=True)
    try:
        run("gh", "run", "watch", str(ids[0]), "--exit-status", "--interval", "20", capture=True)
    except subprocess.CalledProcessError:
        fail(f"de workflow voor {tag} is mislukt: gh run view {ids[0]} --log-failed")


# -- Home Assistant ----------------------------------------------------------------------------------------


def ha_token() -> str:
    if token := os.environ.get("HA_TOKEN"):
        return token.strip()
    if path := os.environ.get("HA_TOKEN_FILE"):
        return Path(path).read_text("utf-8").strip()
    fail("zet HA_TOKEN of HA_TOKEN_FILE (long-lived token van Home Assistant)")
    return ""


async def supervisor(token: str, *calls: tuple[str, str] | tuple[str, str, dict]) -> list[dict]:
    import websockets

    url = HA_URL.replace("https://", "wss://").replace("http://", "ws://") + "/api/websocket"
    async with websockets.connect(url, max_size=None, ping_interval=None) as ws:
        await ws.recv()
        await ws.send(json.dumps({"type": "auth", "access_token": token}))
        if json.loads(await ws.recv()).get("type") != "auth_ok":
            fail("Home Assistant weigerde het token")
        results = []
        for n, (endpoint, method, *data) in enumerate(calls, 1):
            message = {
                "id": n,
                "type": "supervisor/api",
                "endpoint": endpoint,
                "method": method,
                "timeout": 900,
            }
            if data:
                message["data"] = data[0]
            await ws.send(json.dumps(message))
            while True:
                reply = json.loads(await ws.recv())
                if reply.get("id") == n:
                    results.append(reply)
                    break
        return results


async def store_version(token: str) -> str | None:
    (reply,) = await supervisor(token, (f"/store/addons/{ADDON}", "get"))
    return (reply.get("result") or {}).get("version_latest")


async def update_home_assistant(token: str, version: str) -> None:
    await supervisor(token, ("/store/reload", "post"))
    if await store_version(token) != version:
        print("winkel ziet de nieuwe versie nog niet; Supervisor herstarten", flush=True)
        # De verbinding valt weg tijdens de herstart.
        with contextlib.suppress(Exception):
            await supervisor(token, ("/supervisor/restart", "post"))
        for _ in range(30):
            await asyncio.sleep(10)
            try:
                if await store_version(token) == version:
                    break
            except Exception:  # noqa: BLE001 - Supervisor nog niet terug
                continue
        else:
            fail(f"de add-onwinkel ziet {version} niet")
    (reply,) = await supervisor(token, (f"/store/addons/{ADDON}/update", "post"))
    if not reply.get("success"):
        fail(f"bijwerken mislukt: {reply.get('error')}")
    # Home Assistant houdt anders een oude stand vast en biedt een update aan die er niet is.
    request = urllib.request.Request(
        f"{HA_URL}/api/config/config_entries/entry?domain=hassio",
        headers={"Authorization": f"Bearer {token}"},
    )
    entry = json.load(urllib.request.urlopen(request, timeout=30))[0]["entry_id"]
    reload = urllib.request.Request(
        f"{HA_URL}/api/config/config_entries/entry/{entry}/reload",
        method="POST",
        headers={"Authorization": f"Bearer {token}"},
    )
    urllib.request.urlopen(reload, timeout=60).read()


def wait_for_health(version: str) -> None:
    for _ in range(60):
        try:
            health = json.load(urllib.request.urlopen(f"{PUBLIC_URL}/api/health", timeout=15))
            if health.get("version") == version and health.get("ready"):
                print(f"{PUBLIC_URL} draait {version}", flush=True)
                return
        except Exception:  # noqa: BLE001 - de add-on start nog
            pass
        time.sleep(10)
    fail(f"{PUBLIC_URL}/api/health meldt {version} niet binnen 10 minuten")


# -- telefoon ------------------------------------------------------------------------------------------


def install_apk() -> None:
    devices = [
        line.split()[0]
        for line in run("adb", "devices", capture=True).splitlines()[1:]
        if line.strip().endswith("device")
    ]
    if not devices:
        print("geen telefoon via adb; APK overgeslagen", flush=True)
        return
    folder = ROOT / "build" / "release"
    folder.mkdir(parents=True, exist_ok=True)
    apk = folder / "vrijbaan.apk"
    apk.unlink(missing_ok=True)
    # De releasecommit (nieuwe versie in server/pyproject.toml) start android.yml; die APK draagt hetzelfde
    # versienummer als de server. Wacht op precies die run, niet op een oudere.
    sha = run("git", "rev-parse", "HEAD", capture=True)
    for _ in range(60):
        runs = json.loads(
            run(
                "gh",
                "run",
                "list",
                "--workflow",
                "android.yml",
                "--commit",
                sha,
                "--limit",
                "5",
                "--json",
                "databaseId,event",
                capture=True,
            )
        )
        ids = [r["databaseId"] for r in runs if r["event"] == "push"]
        if ids:
            break
        time.sleep(5)
    else:
        fail(f"geen Android-build voor {sha[:7]} gevonden")
    try:
        run("gh", "run", "watch", str(ids[0]), "--exit-status", "--interval", "20", capture=True)
    except subprocess.CalledProcessError:
        fail(f"de Android-build is mislukt: gh run view {ids[0]} --log-failed")
    run("gh", "release", "download", "app-laatste", "-p", "vrijbaan.apk", "-D", str(folder))
    run("adb", "install", "-r", str(apk))
    print("APK geïnstalleerd", flush=True)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("change", help="regel voor de CHANGELOG van de add-on (Engels)")
    parser.add_argument("--version", help="versienummer, standaard de laatste tag + 1 (patch)")
    parser.add_argument("--apk", action="store_true", help="ook de app op de telefoon zetten (adb)")
    args = parser.parse_args()

    token = ha_token()
    step("Controleren")
    check_clean()
    version = args.version or bump(
        max(latest_tag(), current_version(), key=lambda v: tuple(map(int, v.split("."))))
    )
    print(f"nieuwe versie: {version}")

    step(f"Taggen v{version}")
    tag_release(version, args.change)
    step("Wachten op het image en de add-on (GitHub Actions)")
    wait_for_image(version)
    # Home Assistant werkt de add-on ook zelf bij (automatisch bijwerken), maar pas bij zijn eigen
    # periodieke controle; dit doet het meteen.
    step("Home Assistant bijwerken")
    asyncio.run(update_home_assistant(token, version))
    step("Controleren of de nieuwe versie draait")
    wait_for_health(version)
    if args.apk:
        step("App op de telefoon")
        install_apk()
    print(f"\nKlaar: Vrijbaan {version} draait.")


if __name__ == "__main__":
    main()
