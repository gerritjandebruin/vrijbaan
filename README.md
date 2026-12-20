# Vrijbaan

Laat met open data van het [NDW](https://www.ndw.nu/) (Nationaal Dataportaal
Wegverkeer) zien wat er op de snelweg vóór je ligt: matrixborden per strook,
files en afgesloten rijstroken. Vier delen:

- `server/`: Python-server die de feeds ophaalt en per GPS-positie uitrekent
  wat er vóór je ligt (zie [server/README.md](server/README.md)); draait thuis
  als Home Assistant-add-on op `vrijbaan.debruinhoegee.nl`;
- `web/`: webapp, door de server geserveerd;
- `app/`: Android-app, client van dezelfde server, die ook op de achtergrond
  meerijdt en waarschuwt.
- `ios/`: iPhone-app (SwiftUI), dezelfde client voor iOS, met Live Activity op het
  vergrendelscherm (zie [ios/README.md](ios/README.md)).

`core/` is de oorspronkelijke Kotlin-kern, waar de server één-op-één uit is
overgezet; de app gebruikt hem niet meer. De rest van deze README beschrijft
het domein en die kern.

## Hoe het werkt

NDW publiceert op <https://opendata.ndw.nu/> gratis, zonder authenticatie,
gzip-gecomprimeerde DATEX II-XML-feeds. Deze app gebruikt:

| Feed | Inhoud | Status |
|---|---|---|
| `Matrixsignaalinformatie.xml.gz` | Actuele stand van alle matrixborden (rood kruis = strook dicht) | ✅ in gebruik |
| `trafficspeed.xml.gz` | Snelheden/intensiteiten per meetlocatie (filedetectie) | ✅ in gebruik |
| `measurement.xml.gz` | Configuratietabel: locaties (weg, rijbaan, km, lat/lon) van alle meetlocaties | ✅ in gebruik |
| `actueel_beeld.xml.gz` | Incidenten en werk in uitvoering (reden bij een file of afsluiting) | ✅ in gebruik |
| `planningsfeed_brugopeningen.xml.gz` | Geplande brugopeningen, een etmaal vooruit | ✅ in gebruik |
| `planningsfeed_wegwerkzaamheden_en_evenementen.xml.gz` | Geplande afsluitingen van rijkswegen | ✅ in gebruik |

De app haalt beide feeds parallel op en parseert ze streamend (SAX, want de
bestanden zijn groot). Uit de matrixborden komen de afsluitingen (rood kruis,
invoegpijl); uit de snelheidsmetingen komen de files: meetpunten onder de
50 km/u worden per weg en rijbaan geclusterd tot aaneengesloten wegvakken.
Vervolgens koppelt de app beide: per file toont hij de afsluitingen ín de
file of tot 5 km verderop, waarbij "verderop" de rijrichting volgt (op de
rechterrijbaan loopt de hectometrering op, op de linkerrijbaan af).
Optioneel gefilterd op één weg (bijv. "A2").

## Onderweg

De app opent op het tabblad **Onderweg**: locatie staat standaard aan, het
scherm blijft aan en de gegevens verversen elke minuut. Je ziet, net als de
lijst in Flitsmeister, alleen wat er op jouw weg in jouw rijrichting aankomt:

- bovenaan je weg en hectometrering, het bord van het laatste portaal dat je
  passeerde en de gemeten snelheid bij het dichtstbijzijnde meetpunt;
- een snelheidsbalk over 10, 20 of 30 km vooruit (gemiddelde gemeten
  snelheid per stuk weg, groen/oranje/rood);
- een lijst op afstand: portalen met matrixborden (per strook getekend, gelijke
  opeenvolgende portalen samengevoegd tot één regel) en wegvakken met langzaam
  verkeer (< 80 km/u) of file (< 50 km/u), met de gemiddelde snelheid per
  rijstrook (links de linkerstrook), zodat je bij een afritfile ziet welke
  strook vaststaat. Bovenaan staat hetzelfde voor het meetpunt waar je nu bent.
  Staat één kant vast en rijdt de andere door, dan zegt de app dat ook ("Over 1,5
  kilometer staat de rechterstrook vast, links rijdt door"), ook als het wegvak
  gemiddeld nog geen file is.
- sta je in de file, dan zegt de app één keer hoe lang hij nog is en wat daarna komt ("Nog 2,3
  kilometer file, ongeveer 9 minuten. Daarna rijdt het door."), en de vaste melding houdt de
  resterende lengte bij;
- bij een file of afgesloten strook de reden als NDW die meldt (ongeval, pechgeval,
  stilstaand voertuig, voorwerp op de weg, werkzaamheden), en een ongeval of pechgeval
  vóór je ook los, voordat de meetlussen het als file zien;
- een spookrijder vóór je, met een waarschuwing al vanaf 10 km;
- afsluitingen uit de planning van Rijkswaterstaat die nu gelden of binnen drie uur beginnen
  ("Rijbaan dicht vanaf 21:00 tot zo 05:00"); in het Overzicht alle rijkswegen die binnen een
  etmaal dichtgaan;
- beweegbare bruggen op je weg die open staan of binnen een half uur opengaan, met de
  tijden uit de planning van NDW (bijvoorbeeld op de N9 bij Koedijk en Burgervlotbrug);
- bij elke file hoeveel tijd hij kost ("+6 min", ten opzichte van de maximumsnelheid op het bord, anders 100 km/u), en naast
  "Vooruit" het totaal over alle files binnen 10, 20 of 30 km;
- bovenaan de maximumsnelheid hier: het matrixbord van het laatste portaal, of anders het
  verkeersbord langs de weg uit de wegkenmerken van Rijkswaterstaat, met het tijdvak
  ("6-19 u 100, anders 130");
- trajectcontroles: hoe ver tot het begin, of hoe ver nog tot het eind als je
  erin zit, met de maximumsnelheid. Bron is OpenStreetMap (© OpenStreetMap-
  bijdragers); erin rijden herkent de server op elke weg, vooruit kijken alleen
  op wegen met meetlussen. Of een controle aan staat, weet Vrijbaan niet. De app
  waarschuwt één keer, kort voor het begin of bij het inrijden. In het traject
  toont hij je gemiddelde in de sectie en hoe hard je de rest nog mag, en komt
  het gemiddelde boven het maximum, dan zegt hij dat hardop ("gemiddeld 108,
  maximaal 100. Dat is boven de boetegrens. Rijd de rest hooguit 96.").

Overal staan naast de hectometrering ook plaatsnamen: bovenaan "A2 →
Amsterdam, tussen afrit 6 Maarssen en afrit 5 Breukelen", bij een portaal
"bij afrit 7 Utrecht-Centrum" en bij een file "tussen knp. Oudenrijn en afrit
9 Nieuwegein". Die namen komen uit de VILD (Verkeersinformatie Locatie
Database) van NDW, dezelfde tabel waar radio en navigatie hun
verkeersinformatie op baseren. VILD geeft per knooppunt, afrit, kruising en
tunnel/brug de hectometrering, dus de koppeling gaat op weg en kilometer,
zonder internet of coördinaten. De server leest een uittreksel
(`app/src/main/assets/vild_places.csv`, ca. 220 KB; de APK laat het weg); na
een nieuwe VILD-versie ververs je dat met:

```bash
./gradlew :core:generatePlaces
```

Hoe de positie wordt bepaald:

1. de weg is de weg waarvan de weglijn het dichtst bij je ligt, hooguit
   100 m; verder weg toont de app "Geen snelweg in de buurt". Op rijkswegen is
   de weglijn de hoofdrijbaan uit het Nationaal Wegenbestand (NWB, via PDOK),
   met de hectometrering per wegvak; daardoor werkt het ook op een N-weg als de
   N9, waar de meetpunten kilometers uit elkaar liggen. Op andere wegen zijn
   het lijnstukken tussen opeenvolgende meetpunten van één rijbaan. Een
   rijrichting dwars op de weglijn telt als extra afstand, en de weg waar je al
   op zat krijgt 30 m voorsprong, zodat je bij een knooppunt niet heen en weer
   springt. De kilometer wordt op die lijn geïnterpoleerd;
2. de rijrichting volgt uit het verloop van de hectometrering terwijl je rijdt
   (oplopend = rechterrijbaan, aflopend = linker). Tot je daarvoor ver genoeg
   gereden hebt, geldt de kompasrichting van het toestel. Een kort stuk naast
   de weg (verbindingsboog, tunnel) wist de rijrichting niet;
3. alleen borden en meetpunten van jouw rijbaan tellen mee. Meetpunten zonder
   bekende rijbaan worden genegeerd, zodat een file aan de overkant nooit als
   "vóór je" verschijnt.

Het tabblad **Overzicht** bevat de landelijke lijst met files en afsluitingen,
met wegfilter; **Instellingen** locatie, waarschuwingen en het serveradres.

## De app: meerijden op de achtergrond

Waarom een app naast de webapp: een browser stopt GPS en verversen zodra een
navigatie-app in beeld is of het scherm uitgaat. De app rijdt mee in een
foreground service (`driving/DrivingService.kt`) met een vaste melding: die
toont wat er vóór je ligt ("A2 → Amsterdam", "File over 4,1 km · 31 km/u") en
heeft een stopknop. Nadert een file of een afgekruiste strook binnen 2 km,
dan komt er een melding met geluid en, als dat aan staat, een gesproken
waarschuwing waarbij muziek even zachter gaat; eens per plek
(`driving/AheadAlerts.kt`). Na 20 minuten zonder snelweg stopt de dienst
zichzelf; bij het openen van de app start hij weer.

**Feedback** geef je met het potloodje in de kopbalk van de app (in de webapp het tekstballonnetje):
een snelle keuze (bord, file, positie, waarschuwing, anders) en/of een tekst. De laatste positie en het
laatste antwoord van de server gaan mee, als die niet ouder zijn dan een kwartier. Onderweg is
**Markeer** in de vaste melding hetzelfde zonder typen: "hier ging iets mis". De meldingen staan op de
server en geven een pushbericht via Home Assistant als de add-onoptie `feedback_notify` gezet is; lezen
gaat met `uv run tools/feedback.py` (zie [server/README.md](server/README.md#post-apifeedback)).

De **diagnosemodus** (Instellingen) neemt elke rit op als JSON Lines
(`driving/RideRecorder.kt`): elke GPS-positie met nauwkeurigheid en provider,
elke aanvraag met het volledige antwoord en de duur, fouten en waarschuwingen.
Een **Markeer** uit de vaste melding komt ook in de opname.
Delen gaat via **Deel laatste rit**, of met
`adb pull /sdcard/Android/data/nl.vrijbaan.app/files/ritten`. Nalopen en
naspelen tegen de huidige servercode kan met `uv run vrijbaan-rit` (zie
[server/README.md](server/README.md#een-rit-nalopen)).

Een aanvraag aan de server kost ~1 kB: hooguit één per 3 s bij een nieuwe
positie en elke 15 s als je stilstaat, zodat een uur rijden onder 1 MB blijft.
Een mislukte aanvraag (tunnel) wist niets: de vorige weergave blijft staan met
een waarschuwingsregel erboven.

## Projectstructuur

```
core/   Pure Kotlin/JVM-module, geen Android-dependencies:
        - geo/Geo.kt                 Afstand en kompasrichting (haversine)
        - model/RoadPosition.kt      RoadMatcher: GPS-positie -> weg/rijbaan/km
        - model/AheadFinder.kt       Wat ligt er vóór je op deze weg?
        - model/RoadAhead.kt         Onderweg-lijst: portalen, langzame wegvakken,
                                     snelheidsprofiel; DirectionTracker
        - model/Places.kt            PlaceIndex: plaatsnamen (VILD) bij weg + km
        - ndw/VildExtract.kt         VILD-tabel -> uittreksel voor de app
        - tools/GeneratePlaces.kt    Maakt app/src/main/assets/vild_places.csv
        - ndw/NdwClient.kt           HTTP-client (gzip) voor de NDW-feeds
        - ndw/MsiParser.kt           SAX-parser voor Matrixsignaalinformatie (DATEX II)
        - ndw/TrafficSpeedParser.kt  SAX-parser voor trafficspeed (MeasuredDataPublication)
        - ndw/MeasurementSiteTableParser.kt  SAX-parser voor de configuratietabel
        - tools/ValidateFeeds.kt     CLI om parsers tegen de live feeds te valideren
        - model/MatrixSignal.kt      Bord-aspecten (rood kruis, pijl, snelheid, …)
        - model/ClosedLane.kt        LaneClosureDetector + locatie-parsing uit unit-id's
        - model/SpeedMeasurement.kt  Meetpunt + MONIBAS-locatieheuristiek (weg/km/rijbaan)
        - model/SiteLocation.kt      LocationTable: configuratietabel + heuristiek-fallback
        - model/TrafficJam.kt        JamDetector (clustering) + ClosureCorrelator (koppeling)
app/    Android-app (Jetpack Compose, Material 3), client van de server:
        - api/Models.kt              De JSON van de server (kotlinx.serialization)
        - api/VrijbaanApi.kt         HTTP-client (HttpURLConnection)
        - driving/DrivingService.kt  Foreground service: GPS, /api/ahead, melding
        - driving/AheadAlerts.kt     Wanneer waarschuwen; Announcer.kt: melding + spraak
        - driving/DrivingSession.kt  Toestand van de dienst, gedeeld met de schermen
        - ClosuresViewModel.kt       Overzicht en instellingen
        - DeviceLocationProvider.kt  Locatie-updates via de platform-LocationManager
        - MainActivity.kt            Schil: kopbalk, navigatie, dienst starten/stoppen
        - ui/                        Thema, componenten en de drie schermen
```

Zonder Android SDK wordt de `:app`-module automatisch overgeslagen (zie
`settings.gradle.kts`), zodat `./gradlew :core:test` overal draait.

## Schermafbeeldingen

De schermen zijn los van de ViewModel te renderen. Paparazzi tekent ze op de
JVM met echte serverantwoorden uit `app/src/test/resources`, zonder toestel of
emulator. De workflow `android.yml` maakt ze bij elke build (artefact
"schermafbeeldingen"):

```bash
./gradlew :app:recordPaparazziDebug   # schrijft app/src/test/snapshots/
./gradlew :app:verifyPaparazziDebug   # faalt als de UI onbedoeld verandert
```

## Bouwen en testen

```bash
# Domeinlogica testen (geen Android SDK nodig):
./gradlew :core:test

# App bouwen (Android SDK vereist, via ANDROID_HOME of local.properties):
./gradlew :app:assembleDebug
```

Zonder lokale SDK bouwt GitHub Actions de app (`android.yml`). Na een push naar
`main` staat de APK in de pre-release
[app-laatste](https://github.com/gerritjandebruin/vrijbaan/releases/tag/app-laatste).
Hij is getekend met een vaste sleutel uit de GitHub-secrets `VRIJBAAN_KEYSTORE_B64` en
`VRIJBAAN_KEYSTORE_PASSWORD`, zodat een nieuwe build als update over de vorige installeert. Lokaal en in
pull requests tekent Gradle met de eigen debugsleutel van de machine.

## Uitrollen

Een versie gaat live via een tag; de rest doet GitHub Actions:

1. `server-image.yml` test, bouwt het image en zet het op GHCR;
2. de job "addon" zet daarna in `ha-apps` de versie van de add-on gelijk aan de tag, met de tekst
   van de (geannoteerde) tag als regel in de CHANGELOG. Hij schrijft met een deploy key die alleen op
   die repo mag pushen (secret `HASSIO_ADDONS_DEPLOY_KEY`);
3. Home Assistant werkt de add-on zelf bij (automatisch bijwerken staat aan), bij zijn eigen periodieke
   controle; dat kan een paar uur duren.

Niet wachten kan met het uitrolscript, vanaf een schone `main`:

```bash
uv run tools/release.py "What changes (English, for the add-on CHANGELOG)" --apk
```

Het hoogt de versie op (patch, of `--version 0.2.0`), zet de tag en pusht, wacht op de workflow, laat
Home Assistant de update meteen installeren en wacht tot `/api/health` de nieuwe versie meldt; met
`--apk` wacht het daarna op de Android-build van die releasecommit en zet die app op de telefoon die
via adb verbonden is. De app draagt hetzelfde versienummer als de server: `app/build.gradle.kts` leest
het uit `server/pyproject.toml`, het buildnummer (versionCode) blijft gewoon doortellen. Het Home
Assistant-token komt uit `HA_TOKEN` of het bestand in `HA_TOKEN_FILE`. Twee eigenaardigheden van Home
Assistant vangt het af: de add-onwinkel ziet een nieuwe versie soms pas na een herstart van de
Supervisor, en na een update blijft Home Assistant een update aanbieden tot de Supervisor-integratie
herladen is.

## Kanttekening bij de parsers

De parsers zijn gekalibreerd op de live feeds (validatierun 2026-08-28):

- **Snelheden**: NDW publiceert per meetlocatie een snelheid per rijstrook
  én per voertuigklasse. Die worden gemiddeld gewogen naar het aantal
  voertuigen (`numberOfInputValuesUsed`); waarden zonder voertuigen tellen
  niet mee. Een ongewogen gemiddelde liet één vrachtwagen op een lege strook
  even zwaar wegen als de hele middenstrook en zat daardoor structureel te
  laag.
- **Snelheden, foutvlaggen**: waarden met `<dataError>true</dataError>`
  (live het grootste deel van de MONICA- en provinciale meetpunten) tellen
  niet mee, ook niet als intensiteit 0. De snelweglussen (MONIBAS) geven geen
  voertuigaantal per snelheid; daar weegt de snelheid per strook mee naar de
  intensiteit die er direct voor staat.
- **Matrixborden, locatie**: elk bord staat in de live feed (2026-10) als
  twee events met dezelfde `sign_id`: één met alleen de locatie, één met
  alleen het beeld. `MsiParser` voegt die samen. Rijbaan `R`/`L` is de
  hoofdrijbaan; kleine letters zijn verbindingswegen en parallelbanen.
  Strook 1 is de linkerstrook (bevestigd met invoegpijlen in de live feed).
- **Configuratietabel, trajecten**: ca. 75% van de records zijn
  reistijdtrajecten (`ItineraryByIndexedLocations`, bijv. `…ra0`) waarvan de
  coördinaat bij het eindpunt ligt. Die worden overgeslagen; alleen
  meetpunten (`Point`) blijven, precies de locaties uit de snelheidsfeed.
- **GPS-koppeling**: gebruikt weg/km uit de tabel aangevuld met de
  MONIBAS-heuristiek (de snelweglussen hebben in de tabel alleen een code als
  naam) en interpoleert de kilometer tussen de twee dichtstbijzijnde
  meetpunten. `validateFeeds` simuleert ritten naar actieve portalen op beide
  rijbanen en print de Onderweg-lijst die de app dan toont.
- **Matrixborden**: de live feed is geen DATEX II maar een eigen
  NDW-formaat (`NdwVms` met `event`-elementen). Elk bord geeft zijn locatie
  (weg, rijbaan, strook, km) direct mee; waargenomen displaywaarden zijn
  blank, speedlimit, lane_closed, lane_open, restriction_end,
  lane_closed_ahead, merge_left en merge_right. `MsiParser` verwerkt dit
  formaat (en herkent de gedocumenteerde DATEX II-vorm als fallback);
  onbekende displaywaarden worden door `validateFeeds` gerapporteerd.
- **Configuratietabel**: weg, kilometer en rijbaan staan in de live tabel
  niet in aparte elementen maar in de naam van het record (bijv.
  "N470 km 15.391 Re") — `SiteNameParser` haalt ze eruit; coördinaten komen
  uit `locationForDisplay` (100% gevuld). De afstandselementen
  (`offsetDistance`) beschrijven AlertC-offsets, geen hectometrering, en
  worden bewust genegeerd.
- **Meetlocaties zonder bruikbare tabelnaam** vallen per veld terug op de
  MONIBAS-naamconventie van het meetpunt-id
  (`RWS01_MONIBAS_0021hrl0088ra` → A2, hoofdrijbaan links, km 8,8) — zie
  `LocationTable.resolve`. Kon de tabel niet geladen worden, dan draait
  alles volledig op die heuristiek.

Valideer het geheel tegen de live feeds met:

```bash
./gradlew :core:validateFeeds
```

Dat print o.a. element-histogrammen per feed, de dekkingsgraad van de
tabelkoppeling en de displaywaarden die de MSI-mapping nog niet kent, en
schrijft de eerste 512 KB van elke feed naar `build/ndw-samples/`.

## Roadmap

1. **Voorspellen**: historische patronen (spitsstroken, wegwerkzaamheden uit
   `actueel_beeld.xml.gz`) gebruiken om afsluitingen te voorspellen vóór je in de
   file staat.
2. **Kaartweergave** (coördinaten zitten al in `LocationTable`) en
   notificaties op je route.

## Licentie

De code valt onder de [GNU Affero General Public License v3.0](LICENSE) (AGPL-3.0): je mag hem gebruiken,
aanpassen en verspreiden, ook als dienst op een server, mits je je aanpassingen onder dezelfde licentie
openbaar maakt. De data heeft eigen voorwaarden: verkeersdata van [NDW](https://opendata.ndw.nu/) en
trajectcontroles van OpenStreetMap (© OpenStreetMap-bijdragers, ODbL).
