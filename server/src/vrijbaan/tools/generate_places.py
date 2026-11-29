"""Maakt het plaatsnamenbestand uit de nieuwste VILD op opendata.ndw.nu (verschijnt een paar keer per jaar).

    uv run vrijbaan-generate-places [doelbestand]

Standaard schrijft hij naar de assets van de Android-app, zodat app en server hetzelfde bestand delen.
"""

from __future__ import annotations

import re
import sys
import zipfile
from collections import Counter
from pathlib import Path

import httpx

from ..ndw.client import BASE_URL, NdwClient
from ..ndw.vild import extract, read_dbf, write
from ..settings import DEFAULT_PLACES_FILE


def main() -> None:
    target = Path(sys.argv[1] if len(sys.argv) > 1 else DEFAULT_PLACES_FILE).resolve()
    index = httpx.get(f"{BASE_URL}/", timeout=30).text
    candidates = re.findall(r'href="(VILD(\d+)\.(\d+)\.([A-Z])\.zip)"', index)
    if not candidates:
        sys.exit(f"Geen VILD-bestand gevonden op {BASE_URL}")
    file_name = max(candidates, key=lambda m: (int(m[1]), int(m[2]), m[3]))[0]

    zip_path = Path("build/vild") / file_name
    if not zip_path.exists():
        print(f"Downloaden: {file_name}")
        NdwClient().download(f"{BASE_URL}/{file_name}", zip_path)

    with zipfile.ZipFile(zip_path) as archive:
        entry = next(
            (n for n in archive.namelist() if "/" not in n and n.lower().endswith(".dbf")),
            None,
        )
        if entry is None:
            sys.exit(f"Geen VILD-tabel (.dbf) in {file_name}")
        with archive.open(entry) as fh:
            rows = read_dbf(fh)
    result = extract(rows)

    target.parent.mkdir(parents=True, exist_ok=True)
    with target.open("w", encoding="utf-8", newline="\n") as out:
        write(result, out, file_name.removesuffix(".zip"))

    print(f"{len(rows)} VILD-records gelezen uit {file_name}")
    for kind, count in sorted(Counter(p.kind.value for p in result.places).items()):
        print(f"  {kind:<10} {count:,}")
    known = sum(1 for s in result.segments if s.km_increases_towards_to is not None)
    print(f"  wegvakken: {len(result.segments)}, richting bekend: {known}")
    print(f"Geschreven: {target} ({target.stat().st_size // 1024} KB)")


if __name__ == "__main__":
    main()
