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
  verkeer (< 80 km/u) of file (< 50 km/u).

Overal staan naast de hectometrering ook plaatsnamen: bovenaan "A2 →
Amsterdam, tussen afrit 6 Maarssen en afrit 5 Breukelen", bij een portaal
"bij afrit 7 Utrecht-Centrum" en bij een file "tussen knp. Oudenrijn en afrit
9 Nieuwegein". Die namen komen uit de VILD (Verkeersinformatie Locatie
Database) van NDW, dezelfde tabel waar radio en navigatie hun
verkeersinformatie op baseren. VILD geeft per knooppunt, afrit, kruising en
tunnel/brug de hectometrering, dus de koppeling gaat op weg en kilometer,
zonder internet of coördinaten. De app draagt een uittreksel mee
(`app/src/main/assets/vild_places.csv`, ca. 220 KB); na een nieuwe
VILD-versie ververs je dat met:

```bash
./gradlew :core:generatePlaces
```

Hoe de positie wordt bepaald:

1. de weg is de weg waarvan de weglijn (lijnstukken tussen opeenvolgende
   meetpunten van dezelfde bron en rijbaan) het dichtst bij je ligt, hooguit
   100 m; verder weg toont de app "Geen snelweg in de buurt". De kilometer
   wordt op die lijn geinterpoleerd. `validateFeeds` meet hoeveel punten
   halverwege twee meetlussen goed gekoppeld worden (live: 100%);
2. de rijrichting volgt uit het verloop van de hectometrering terwijl je rijdt
   (oplopend = rechterrijbaan, aflopend = linker). Tot je daarvoor ver genoeg
   gereden hebt, geldt de kompasrichting van het toestel;
3. alleen borden en meetpunten van jouw rijbaan tellen mee. Meetpunten zonder
   bekende rijbaan worden genegeerd, zodat een file aan de overkant nooit als
   "vóór je" verschijnt.

Het tabblad **Overzicht** bevat de landelijke lijst met files en afsluitingen,
met wegfilter, en de instellingen (locatie, verversinterval).

De configuratietabel met meetlocaties wordt op de telefoon bewaard en hooguit
eens per week opnieuw gedownload; mislukt dat, dan blijft de oude kopie in
gebruik.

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
app/    Dunne Android-module (Jetpack Compose, Material 3):
        - ClosuresViewModel.kt       Ophalen op Dispatchers.IO, UI-state, GPS-matching
        - DeviceLocationProvider.kt  Locatie-updates via de platform-LocationManager
        - MainActivity.kt            Schil: kopbalk, navigatie, effecten (GPS, verversen)
        - ui/Theme.kt                Kleuren (licht/donker), verkeerskleuren, typografie
        - ui/Components.kt           Wegschild, matrixbord, snelheidsbalk, tijdlijn
        - ui/DrivingScreen.kt        Onderweg: kopkaart + tijdlijn van wat er aankomt
        - ui/OverviewScreen.kt       Landelijke files en afsluitingen
        - ui/SettingsScreen.kt       Locatie, verversinterval, herkomst gegevens
```

Alle domeinlogica zit in `core`, zodat die zonder Android SDK of emulator
getest kan worden. Zonder Android SDK wordt de `:app`-module automatisch
overgeslagen (zie `settings.gradle.kts`), zodat `./gradlew :core:test` overal
draait — ook in CI.

## Schermafbeeldingen

De schermen zijn los van de ViewModel te renderen. Paparazzi tekent ze op de
JVM met voorbeelddata (nagebootst naar een live situatie op de A1), zonder
toestel of emulator:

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
   `incidents.xml.gz`) gebruiken om afsluitingen te voorspellen vóór je in de
   file staat.
2. **Kaartweergave** (coördinaten zitten al in `LocationTable`) en
   notificaties op je route.
