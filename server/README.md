# Vrijbaan-server

Python-versie van de Vrijbaan-kern, als server. Hij haalt elke minuut de NDW-feeds op (matrixborden en
snelheden) en beantwoordt per GPS-positie de vraag *wat ligt er vóór mij op deze weg?* Een webapp of
de Android-app krijgt dan een paar KB per aanvraag in plaats van zelf ~2 MB aan feeds per minuut op te
halen en te parsen. Dat lost ook op dat een browser de feeds niet direct mag ophalen (NDW stuurt geen
CORS-headers).

De logica is één-op-één overgezet uit de Kotlin-module `core`, inclusief de tests en de kalibratie op de
live feeds; zie de README in de root voor de afwegingen achter de parsers.

## Draaien

```bash
cd server
uv sync
uv run uvicorn vrijbaan.api:app --host 0.0.0.0 --port 8000
```

Bij de eerste start downloadt hij de configuratietabel (`measurement.xml.gz`, ~10 MB) naar `data/` en
parseert hem (~8 s); daarna is hij een week geldig. Tot dan antwoordt `/api/ahead` met
`awaiting_data`.

NDW publiceert beide feeds eens per minuut, rond :10 seconden. De server haalt ze daarom elke minuut op
:13 op (voorwaardelijk, dus een ongewijzigde feed kost alleen een 304) en probeert het een paar keer
opnieuw met 5 s ertussen als een feed nog niet vernieuwd is. Een ronde (beide feeds downloaden en
parsen) duurt 3-4 s, dus de gegevens zijn hooguit ~10 s oud ten opzichte van de publicatie. Vaker
ophalen levert niets op. `/api/health` toont die leeftijd per feed.

| Omgevingsvariabele | Standaard | |
|---|---|---|
| `VRIJBAAN_DATA_DIR` | `server/data` | waar de configuratietabel bewaard wordt |
| `VRIJBAAN_PLACES_FILE` | `app/src/main/assets/vild_places.csv` | plaatsnamen (VILD), gedeeld met de app |
| `VRIJBAAN_REFRESH_SECONDS` | `60` | verversinterval van de feeds |
| `VRIJBAAN_REFRESH_OFFSET_SECONDS` | `13` | hoeveel seconden na de hele minuut er wordt opgehaald |
| `VRIJBAAN_CORS_ORIGINS` | `*` | toegestane origins, kommagescheiden |
| `VRIJBAAN_WEB_DIR` | `web/dist` | de gebouwde webapp; bestaat de map, dan serveert de server hem op `/` |

## Uitrollen

De `Dockerfile` in de root van de repo bouwt server en webapp samen tot één image. Bij een versietag
(`git tag v0.1.0 && git push origin v0.1.0`) test de workflow `server-image.yml` alles en publiceert hij
`ghcr.io/gerritjandebruin/{aarch64,amd64}-vrijbaan:<versie>`. Thuis draait dat image als Home
Assistant-add-on uit [ha-apps](https://github.com/gerritjandebruin/ha-apps); daar staat ook
hoe Home Assistant bij het (privé) image komt. Los kan ook:

```bash
docker run -p 8000:8000 -v vrijbaan-data:/data ghcr.io/gerritjandebruin/amd64-vrijbaan:0.1.0
```

## API

### `GET /api/ahead`

| Parameter | |
|---|---|
| `lat`, `lon` | GPS-positie |
| `bearing` | kompasrichting (0 = noord), optioneel; stuur bij stilstand de laatst bekende mee |
| `lookahead` | hoe ver vooruit, km (1-50, standaard 20) |
| `road`, `anchor_km`, `direction` | de `tracker` uit het vorige antwoord |

De rijrichting volgt uit het verloop van de hectometrering (oplopend = rechterrijbaan, `R`; aflopend =
linker, `L`). De server houdt per client niets bij: de client stuurt de `tracker` uit het vorige antwoord
terug. Zolang je nog niet ver genoeg gereden hebt, geldt de kompasrichting. Ook bij `off_road` komt de
meegestuurde tracker terug, zodat een verbindingsboog of tunnel de rijrichting niet wist; een andere weg
of een sprong van meer dan 10 km begint opnieuw. De `road` uit de tracker geeft die weg bij de koppeling
30 m voorsprong (knooppunten).

Welke weg en kilometer: op rijkswegen de hoofdrijbanen uit het NWB (`roads.py`; PDOK-WFS
`nwbwegen:wegvakken`, ~6.100 wegvakken, wekelijks ververst en bewaard in `data/nwb-hoofdrijbanen-2.json`,
1 MB). Het NWB noemt de N9 "N9", de configuratietabel "A9"; de weglijn krijgt de naam uit de tabel, anders
vallen borden en meetpunten weg. Op andere wegen lijnstukken tussen meetpunten van één rijbaan; meetpunten
zonder rijbaan (verbindingswegen) vormen alleen een lijn op wegen die niets anders hebben.

Antwoord (ingekort):

```json
{
  "status": "on_road",
  "updated_at": 1795000000.0,
  "tracker": {"road": "A2", "anchor_km": 113.2, "direction": "R"},
  "position": {"road": "A2", "carriageway": "R", "km": 113.2, "distance_to_road_m": 4},
  "place": {"towards": "'s-Hertogenbosch", "label": "tussen knp. Empel en afrit 20 Rosmalen-West"},
  "speed_here_kmh": 104, "sign_here_kmh": null,
  "profile": [{"from_km": 0.0, "to_km": 2.0, "average_speed_kmh": 101}],
  "items": [
    {"type": "slow", "distance_km": 4.1, "until_distance_km": 6.3, "level": "jam",
     "average_speed_kmh": 31, "min_speed_kmh": 18, "is_here": false,
     "lanes": [{"lane": 1, "average_speed_kmh": 44}, {"lane": 2, "average_speed_kmh": 18}]},
    {"type": "gantry", "distance_km": 6.0, "until_distance_km": 6.6, "gantry_count": 3, "km": 119.2,
     "has_closure": true, "lanes": [{"lane": 1, "aspect": "speed_limit", "speed_limit_kmh": 70},
                                    {"lane": 4, "aspect": "red_cross", "speed_limit_kmh": null}]}
  ]
}
```

`lanes` bij een langzaam wegvak is de gemiddelde snelheid per rijstrook over dat wegvak, en
`lane_speeds_here` hetzelfde bij het dichtstbijzijnde meetpunt; beide leeg als minder dan twee stroken
bekend zijn. De meetlussen meten per strook; welke `measuredValue index` bij welke strook hoort, staat
in de configuratietabel (alleen de snelheid voor alle voertuigen telt, een spitsstrook komt rechts naast
de hoogste strook).

`cause` en `cause_label` bij een file of een portaal met een afgesloten strook zeggen waarom:
`accident` (ongeval), `breakdown` (pechgeval), `vehicle` (stilstaand voertuig), `obstruction` (voorwerp op
de weg) of `roadworks` (werkzaamheden); `null` als er niets gemeld is. `incidents` zijn ongevallen,
pechgevallen, stilstaande voertuigen en voorwerpen vóór je die geen reden bij een file of afsluiting zijn
geworden (`type`, `distance_km`, `km`, `kind`, `label`); werkzaamheden staan alleen als reden, want
werkvakken liggen er soms een jaar. Bron is de NDW-feed `actueel_beeld` (DATEX II 3, elke minuut;
`ndw/situations.py`). Elk record heeft coördinaten, en `incidents.py` koppelt die met dezelfde
wegkoppeling als de GPS aan weg, rijbaan en kilometer. Een incident hoort bij een file als het tussen
300 m vóór het begin en 1 km voorbij de kop ligt, bij een afsluiting tot 2 km voorbij het portaal; bij
meer dan één wint ongeval boven pechgeval, stilstaand voertuig, voorwerp en werkzaamheden. Een spookrijder
(`wrong_way`) is nooit de reden van een file maar staat altijd los in `incidents`, ook op een afrit, en
op beide rijbanen als NDW geen richting geeft.

`bridges` zijn beweegbare bruggen op jouw weg binnen `lookahead` die nu open zijn (`is_open`) of binnen
een half uur opengaan, met `opens_at` en `closes_at` (epoch-seconden) en `near` (plaatsnaam). Bron is de
NDW-planningsfeed `planningsfeed_brugopeningen.xml.gz` (ongeveer een etmaal vooruit, elke 5 minuten
opgehaald; `bridges.py`). Een brug telt alleen als zijn punt binnen 40 m van een weglijn ligt, en geldt
dan voor beide rijrichtingen. Op wegen die Vrijbaan kent, zijn dat er een handvol, zoals de N9 bij
Koedijk en Burgervlotbrug; de rest ligt in provinciale en gemeentelijke wegen.

`planned` (in `/api/ahead`) zijn afsluitingen op jouw weg en rijbaan binnen `lookahead` die nu gelden of
binnen drie uur beginnen (`start`, `end` in epoch-seconden, `active`, `label` "rijbaan dicht" of "weg
dicht"); `/api/overview` geeft onder `planned` alle rijkswegen die nu dicht zijn of binnen een etmaal
dichtgaan, met `towards` en `between`. Bron is de NDW-feed `planningsfeed_wegwerkzaamheden_en_evenementen`
(~13 MB, elk uur; `planned.py`). Alleen records van Rijkswaterstaat tellen, alleen een rijbaan of weg die
helemaal dicht is, en alleen als begin en eind binnen 30 m van dezelfde weg en rijbaan liggen: records
van gemeenten over een straat vlak naast de snelweg koppelen anders aan die snelweg. Een terugkerend
tijdvak (elke nacht) staat er niet in; begin en eind zijn die van het hele werk.

`delay_minutes` bij een langzaam wegvak is de extra reistijd vanaf je positie ten opzichte van de
maximumsnelheid op het verkeersbord van dat stuk, nu (dus 's nachts 130 waar overdag 100 geldt; zie
`legal_speed_kmh`), en 100 km/u waar die niet bekend is. Tussen twee meetpunten geldt het gemiddelde van
beide, en onder 5 km/u telt 5 km/u. Bovenin het antwoord staat `delay_minutes` opgeteld over alle files en
langzame stukken binnen `lookahead`.

`legal_speed_kmh` is de maximumsnelheid van het verkeersbord langs de weg op jouw rijbaan, met een
tijdvak al toegepast in Nederlandse tijd; `legal_speed_note` geeft het tijdvak ("6-19 u 100, anders 130"),
anders `null`. Een matrixbord (`sign_here_kmh`) gaat voor. Bron is het Wegkenmerkenbestand van
Rijkswaterstaat (WFS `maximum_snelheden_wegen:maximum_snelheden_per_wegvak`, alleen hoofdrijbanen van
rijkswegen, ~13.400 regels, wekelijks ververst en bewaard in `data/maximumsnelheden.json`;
`speedlimits.py`). Elke regel hangt aan een NWB-wegvak-id, voor een deel van het wegvak (`van`-`naar`)
en een of beide richtingen; via de NWB-weglijn wordt dat weg, rijbaan en kilometer. Zo is 98% van de
rijkswegkilometers gedekt; buiten de rijkswegen is het `null`.

`section_controls` zijn de trajectcontroles waar je in rijdt (`is_here`, met `until_distance_km` tot
het eind) of die op jouw weg en rijbaan binnen `lookahead` beginnen, ook bij `off_road`. Ze staan los
van `items`, zodat een client die ze niet kent het antwoord gewoon leest. Bron is OpenStreetMap
(relaties `type=enforcement` + `enforcement=average_speed`). De workflow `trajectcontroles.yml` haalt ze
elke maandag bij Overpass op en zet ze in de release `data-trajectcontroles`; de server haalt die kopie
wekelijks op en bewaart hem in `data/trajectcontroles.json`. Overpass zelf vraagt de server alleen als
de kopie er niet is, want een thuis-IP wordt na te veel zware vragen geblokkeerd; vermeld bij gebruik "© OpenStreetMap-bijdragers" (ODbL). Uit de
wegdelen van elke relatie bouwt de server de route van begin tot eind:

- **erin**: binnen 40 m van de route en in de rijrichting ervan (de client moet dus `bearing` meesturen,
  bij stilstand de laatst bekende). Dat werkt op elke weg, ook zonder meetlussen;
- **vóór je**: begin en eind gekoppeld aan weg en hectometrering, dus alleen op wegen met meetlussen.

OpenStreetMap deelt een traject op in secties zoals het OM ze handhaaft; aaneensluitende secties
komen als één traject terug (`section_count`, `length_km` van het geheel). `max_speed_kmh` is wat
nu geldt: de tijdregels uit `maxspeed:conditional` (bijvoorbeeld `130 @ (19:00-06:00)`) worden in
Nederlandse tijd toegepast, met `max_speed_note` als leesbare uitleg. Een regel met een voorwaarde
tussen aanhalingstekens ("bij grote verkeersdrukte") kan de server niet beoordelen: dan geldt de
basissnelheid en staat `max_speed_depends_on_signs` aan. `section_osm_id`, `section_until_km` en
`section_length_km` beschrijven de huidige sectie; het OM middelt per sectie, en daarmee rekent de
client je gemiddelde, de toegestane snelheid tot het eind en de minimale resttijd uit.
`matrix_speeds_kmh` noemt de snelheden op matrixborden in het traject die van `max_speed_kmh` afwijken
(het laatst gepasseerde portaal als je erin zit, plus de portalen vóór je; alleen bij `on_road`).
Volgens het OM staat een trajectcontrole uit zodra de borden een afwijkende snelheid tonen; dan geldt
het bord. Of een controle verder aan staat, is niet bekend. Ontbreekt er een of klopt er iets niet, verbeter het dan in OpenStreetMap.

`status` is `on_road`, `off_road` (geen snelweg binnen 100 m) of `awaiting_data`. Strook 1 is de
linkerstrook. `aspect` is een van `red_cross`, `merge_left`, `merge_right`, `closed_ahead`, `speed_limit`,
`lane_open`, `end_of_restrictions`, `blank`, `unknown`.

### `GET /api/overview?road=A2`

Landelijke files, elk met de afsluitingen erin of tot 5 km verderop, plus alle afsluitingen; optioneel
gefilterd op één weg.

### `GET /api/route?road=A2&carriageway=R&from_km=30&to_km=75`

De coördinaten van de snelweglussen langs een weg, in rijrichting (van `from_km` naar `to_km`). De
webapp gebruikt dit voor de ritsimulatie.

### `GET /api/section_controls`

Alle trajectcontroles als GeoJSON (`FeatureCollection`), één `LineString` per sectie en rijrichting, met
`name`, `road`, `max_speed_kmh`, `max_speed_conditional`, `length_km` en een link naar de relatie in
OpenStreetMap. Direct in te laden in Kepler.gl of QGIS. Gegevens © OpenStreetMap-bijdragers (ODbL).

### `POST /api/feedback`

Een melding uit de app of de webapp, als JSON: `client` (`android` of `web`), `text` (hooguit 1000
tekens) en/of `category` (`sign`, `jam`, `position`, `alert`, `other`, of `mark` van de knop Markeer),
en optioneel `version`, `lat`, `lon`, `accuracy_m`, `bearing`, `speed_kmh` en `ahead` (het laatste
antwoord van `/api/ahead`). Antwoord `201` met het `id`. De server zet er `received_at` en
`server_version` bij en schrijft één regel in `feedback.jsonl` in de datamap (`feedback.py`). Een
regel boven 64 kB verliest `ahead`; boven 20 MB in totaal geeft de server `503`.

`GET /api/feedback?since=<epoch>` geeft de meldingen terug, alleen met `Authorization: Bearer <token>`.
Het token is de add-onoptie `feedback_token` (in `/data/options.json`) of `VRIJBAAN_FEEDBACK_TOKEN`;
zonder token, of met een fout token, geeft de server `404`. Vanaf de laptop:

```bash
uv run tools/feedback.py --token-instellen   # eenmalig: nieuw token in de add-on, add-on herstart
uv run tools/feedback.py --dagen 7           # meldingen van de laatste week
uv run tools/feedback.py --json              # ruw, met het antwoord van de server erbij
```

Het script haalt het token zelf uit de add-on, met `HA_TOKEN` zoals `tools/release.py`.

**Pushbericht.** Met de add-onoptie `feedback_notify` (of `VRIJBAAN_FEEDBACK_NOTIFY`) stuurt de server
bij elke nieuwe melding een bericht via die notify-actie van Home Assistant (`notify.py`), bijvoorbeeld
`mobile_app_fairphone_6_gj`. De add-on mag daarvoor Home Assistant aanroepen (`homeassistant_api`),
met het `SUPERVISOR_TOKEN` dat de Supervisor zet. Hooguit één bericht per minuut: wat daartussen
binnenkomt, gaat samen in één bericht. Leeg zet het uit.

```bash
uv run tools/feedback.py --melding mobile_app_fairphone_6_gj   # aan, add-on herstart
uv run tools/feedback.py --melding ""                          # uit
```

### `GET /api/health`

Of er gegevens zijn, hoe oud ze zijn (laatste ronde, en per feed sinds de publicatie door NDW), de
laatste fout en het netwerkverbruik van de server.

## Ontwikkelen

```bash
uv run pytest
uv run ruff check . && uv run ruff format .
uv run vrijbaan-validate            # hele keten tegen de live feeds
uv run vrijbaan-generate-places     # plaatsnamen opnieuw uit de nieuwste VILD
uv run vrijbaan-rit rit.jsonl       # een rit nalopen, zie hieronder
```

### Een rit nalopen

`vrijbaan-rit` leest een opname uit de diagnosemodus van de app (`rit-….jsonl`) of de log van de add-on,
waarin uvicorn elke `/api/ahead` met positie, koers en tracker logt (wel zonder antwoord). Hij toont een
tijdlijn met alleen de veranderingen: wegwissels, `off_road`, onbekende rijrichting, fouten,
waarschuwingen en markeringen, en een samenvatting met GPS-nauwkeurigheid en duur van de aanvragen.

```bash
uv run vrijbaan-rit rit-2026-12-10-081903.jsonl
uv run vrijbaan-rit addon.log --van "2026-12-09 08:15" --tot "2026-12-09 09:30" --opnieuw
```

`--opnieuw` koppelt elke positie opnieuw met de code van nu en de tabel en NWB-weglijnen in `data/`, met
de tracker zoals de app hem doorgeeft; `--alles` toont elke aanvraag.

`vrijbaan-validate` print dekkingsgraden, files, afsluitingen, displaywaarden die de mapping nog niet
kent, hoe goed de GPS-koppeling halverwege twee meetlussen is, een paar gesimuleerde ritten en wat een
aanvraag kost. Validatierun 2026-11-29: 99,8% goed gekoppeld, `/api/ahead` mediaan 1,1 kB (0,4 kB
gzip), 8 ms per aanvraag.

De parsers gebruiken `lxml.etree.iterparse`: lxml leest de XML in C en levert per record (meetlocatie,
bordevent, tabelrecord) een element op, waarbinnen Python alleen de relevante tags langsloopt. Op de live
feeds van 2026-11-29 gaf dat exact dezelfde uitkomst als de eerdere SAX-parsers, met de snelheden in
2,2 s in plaats van 4,0 s en de configuratietabel in 8,5 s in plaats van 21 s; de matrixborden bleven
~1,2 s.
