# Vrijbaan

Android-app die met open data van het [NDW](https://www.ndw.nu/) (Nationaal
Dataportaal Wegverkeer) laat zien of in een file verderop een rijstrook is
afgesloten — en zo ja, welke. De eerste versie toont de actuele stand van de
matrixborden (rood kruis, invoegpijlen); voorspellen komt in latere iteraties.

## Hoe het werkt

NDW publiceert op <https://opendata.ndw.nu/> gratis, zonder authenticatie,
gzip-gecomprimeerde DATEX II-XML-feeds. Deze app gebruikt:

| Feed | Inhoud | Status |
|---|---|---|
| `Matrixsignaalinformatie.xml.gz` | Actuele stand van alle matrixborden (rood kruis = strook dicht) | ✅ in gebruik |
| `trafficspeed.xml.gz` | Snelheden/intensiteiten per meetlocatie (filedetectie) | ✅ in gebruik |
| `measurement.xml.gz` | Configuratietabel: locaties (weg, rijbaan, km, lat/lon) van alle meetlocaties | ✅ in gebruik |
| `incidents.xml.gz` | Actuele incidenten (context bij een afsluiting) | 🔜 gepland |

De app haalt beide feeds parallel op en parseert ze streamend (SAX, want de
bestanden zijn groot). Uit de matrixborden komen de afsluitingen (rood kruis,
invoegpijl); uit de snelheidsmetingen komen de files: meetpunten onder de
50 km/u worden per weg en rijbaan geclusterd tot aaneengesloten wegvakken.
Vervolgens koppelt de app beide: per file toont hij de afsluitingen ín de
file of tot 5 km verderop, waarbij "verderop" de rijrichting volgt (op de
rechterrijbaan loopt de hectometrering op, op de linkerrijbaan af).
Optioneel gefilterd op één weg (bijv. "A2").

## Projectstructuur

```
core/   Pure Kotlin/JVM-module, geen Android-dependencies:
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
app/    Dunne Android-module (Jetpack Compose, Material 3):
        - ClosuresViewModel.kt  Ophalen op Dispatchers.IO, UI-state
        - MainActivity.kt       Wegfilter, verversknop, lijst met afsluitingen
```

Alle domeinlogica zit in `core`, zodat die zonder Android SDK of emulator
getest kan worden. Zonder Android SDK wordt de `:app`-module automatisch
overgeslagen (zie `settings.gradle.kts`), zodat `./gradlew :core:test` overal
draait — ook in CI.

## Bouwen en testen

```bash
# Domeinlogica testen (geen Android SDK nodig):
./gradlew :core:test

# App bouwen (Android SDK vereist, via ANDROID_HOME of local.properties):
./gradlew :app:assembleDebug
```

## Kanttekening bij de parser

De parser is gebouwd tegen de gedocumenteerde DATEX II v2-structuur
(`VmsPublication`) en een synthetische testfixture
(`core/src/test/resources/msi-sample.xml`); hij leunt bewust alleen op
elementnamen, niet op exacte nesting. Valideer de pictogram-mapping tegen de
live feed voordat je hierop vertrouwt:

```bash
curl -s https://opendata.ndw.nu/Matrixsignaalinformatie.xml.gz | zcat | head -c 20000
```

Wijkt de live feed af, dan zijn `MsiParser.kt` en
`SignalAspect.fromPictogramDescription` de plekken om aan te passen.

Meetlocaties worden primair gekoppeld via de NDW-configuratietabel
(`measurement.xml.gz`); per veld vult de MONIBAS-naamconventie van het
meetpunt-id (`RWS01_MONIBAS_0021hrl0088ra` → A2, hoofdrijbaan links, km 8,8)
de gaten — zie `LocationTable.resolve`. Kon de tabel niet geladen worden, dan
draait alles volledig op die heuristiek. De matrixborden (VMS-units) hebben
geen vergelijkbare open configuratietabel in deze feedset en blijven dus op
unit-id-parsing. Valideer het geheel tegen de live feeds met:

```bash
./gradlew :core:validateFeeds
```

Dat print o.a. de dekkingsgraad van de tabelkoppeling en de
pictogram-omschrijvingen die de MSI-mapping nog niet kent.

## Roadmap

1. **Voorspellen**: historische patronen (spitsstroken, wegwerkzaamheden uit
   `incidents.xml.gz`) gebruiken om afsluitingen te voorspellen vóór je in de
   file staat.
2. **Kaartweergave** (coördinaten zitten al in `LocationTable`) en
   notificaties op je route.
