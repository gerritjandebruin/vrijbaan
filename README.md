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

## Rijden met GPS

Zet je "Gebruik mijn locatie" aan, dan beantwoordt de app de vraag waarvoor
hij bedacht is: *wat ligt er vóór mij?* De koppeling loopt via de coördinaten
uit de configuratietabel — de enige kolom die daar 100% gevuld is:

1. het dichtstbijzijnde meetpunt binnen 1 km bepaalt weg en hectometrering;
2. de kompasrichting van je toestel wordt vergeleken met de richting waarin
   de hectometrering van die weg oploopt: mee is de rechterrijbaan, tegen is
   de linkerrijbaan;
3. vervolgens toont de app files en afsluitingen tot 10 km vóór je, in
   rijrichting, met de afstand erbij.

Sta je stil in de file, dan geeft GPS geen richting meer; de app houdt dan de
laatste bruikbare richting vast. Locatie is optioneel — zonder toestemming
werkt het handmatige wegfilter gewoon.

## Automatisch verversen

Matrixborden wisselen per minuut, dus data die je bij vertrek ophaalde is
onderweg waardeloos. Met de keuze **Uit · 1 min · 2 min · 5 min** houdt de app
zichzelf bij zolang het scherm aan staat (`repeatOnLifecycle(RESUMED)` — in je
zak verbruikt hij niets). Bovenin staat altijd hoe vers de weergave is:
"Bijgewerkt 14:32 (2 min geleden)".

Twee keuzes die het onderweg bruikbaar houden:

- **Een mislukte ronde wist niets.** Rijd je door een tunnel, dan blijven de
  vorige gegevens staan met een waarschuwingsregel erboven. Verouderd met
  vermelding is bruikbaarder dan een leeg scherm.
- **Voorwaardelijke aanvragen.** De client onthoudt `ETag` en `Last-Modified`
  per feed en stuurt ze mee; antwoordt NDW met 304, dan wordt er niets
  gedownload en niets herparsed. Hoeveel dat scheelt meet
  `./gradlew :core:validateFeeds` onderaan zijn rapport, inclusief een
  schatting van het dataverbruik per uur rijden bij elk interval. De app toont
  zelf ook het verbruik van de sessie.

## Projectstructuur

```
core/   Pure Kotlin/JVM-module, geen Android-dependencies:
        - geo/Geo.kt                 Afstand en kompasrichting (haversine)
        - model/RoadPosition.kt      RoadMatcher: GPS-positie -> weg/rijbaan/km
        - model/AheadFinder.kt       Wat ligt er vóór je op deze weg?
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
        - ClosuresViewModel.kt       Ophalen op Dispatchers.IO, UI-state, GPS-matching
        - DeviceLocationProvider.kt  Locatie-updates via de platform-LocationManager
        - MainActivity.kt            Wegfilter, "vóór je"-sectie, lijsten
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

## Kanttekening bij de parsers

De parsers zijn gekalibreerd op de live feeds (validatierun 2026-08-28):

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
   `incidents.xml.gz`) gebruiken om afsluitingen te voorspellen vóór je in de
   file staat.
2. **Kaartweergave** (coördinaten zitten al in `LocationTable`) en
   notificaties op je route.
