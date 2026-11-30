"""Zet de versie van de Vrijbaan-add-on in een checkout van hassio-addons en voegt een CHANGELOG-regel toe.

    python tools/bump_addon.py <pad naar hassio-addons> <versie> "<regel voor de CHANGELOG>"

Gebruikt door de workflow server-image.yml (job "addon") na een geslaagde build van het image. Doet niets
en meldt dat, als de add-on al op die versie staat. Geen afhankelijkheden buiten de standaardbibliotheek.
"""

from __future__ import annotations

import re
import sys
from pathlib import Path


def bump(addons: Path, version: str, change: str) -> bool:
    config = addons / "vrijbaan" / "config.yaml"
    text = config.read_text("utf-8")
    if re.search(rf'^version: "{re.escape(version)}"', text, re.MULTILINE):
        return False
    config.write_text(
        re.sub(r'^version: ".*"', f'version: "{version}"', text, count=1, flags=re.MULTILINE),
        "utf-8",
        newline="\n",
    )
    changelog = addons / "vrijbaan" / "CHANGELOG.md"
    log = changelog.read_text("utf-8")
    entry = f"## {version}\n\n- {change}\n\n"
    changelog.write_text(log.replace("# Changelog\n\n", f"# Changelog\n\n{entry}", 1), "utf-8", newline="\n")
    return True


if __name__ == "__main__":
    path, version, change = sys.argv[1], sys.argv[2], sys.argv[3]
    if bump(Path(path), version, change):
        print(f"Add-on bijgewerkt naar {version}")
    else:
        print(f"Add-on staat al op {version}")
