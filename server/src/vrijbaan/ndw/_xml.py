"""Gemeenschappelijke basis voor de NDW-parsers: `lxml.etree.iterparse` per record.

lxml leest de XML in C en levert pas een element op als een record (een meetlocatie, een bordevent,
een tabelrecord) compleet is; Python kijkt alleen nog naar dat ene record, dat daarna weer wordt
weggegooid. Dat is enkele keren sneller dan een SAX-handler die voor elk element en elk stukje tekst
wordt aangeroepen, en het geheugen blijft klein.

De parsers leunen alleen op lokale elementnamen, niet op de exacte nesting of namespaces: de
NDW-schema's verschillen per versie in schrijfwijze en nesting.
"""

from __future__ import annotations

from collections.abc import Iterator
from typing import IO

from lxml import etree

XSI_TYPE = "{http://www.w3.org/2001/XMLSchema-instance}type"


_LOCAL_NAMES: dict[str, str] = {}


def local(element: etree._Element) -> str | None:
    """Lokale naam zonder namespace; None voor commentaar en processing instructions."""
    tag = element.tag
    if not isinstance(tag, str):
        return None
    # Een feed kent maar een paar tientallen tags; onthouden scheelt honderdduizenden splitsingen.
    name = _LOCAL_NAMES.get(tag)
    if name is None:
        name = _LOCAL_NAMES[tag] = tag.rpartition("}")[2]
    return name


def text(element: etree._Element) -> str:
    """Alle tekst binnen het element, ook van kindelementen (`<sign_id><uuid>x</uuid></sign_id>`)."""
    return "".join(element.itertext()).strip()


def records(source: IO[bytes], *names: str) -> Iterator[etree._Element]:
    """De elementen met deze lokale namen, in documentvolgorde; elk wordt na gebruik opgeruimd."""
    context = etree.iterparse(
        source,
        events=("end",),
        tag=[f"{{*}}{n}" for n in names],
        resolve_entities=False,
        no_network=True,
        huge_tree=True,
    )
    for _, element in context:
        yield element
        element.clear(keep_tail=True)
        # Ook de al verwerkte voorgangers loslaten, anders groeit de boom alsnog mee.
        parent = element.getparent()
        if parent is not None:
            while element.getprevious() is not None:
                del parent[0]
