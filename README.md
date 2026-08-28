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
| `trafficspeed.xml.gz` | Snelheden/intensiteiten per meetlocatie (filedetectie) | 🔜 gepland |
| `incidents.xml.gz` | Actuele incidenten (context bij een afsluiting) | 🔜 gepland |

De app haalt de matrixbordfeed op, parseert die streamend (SAX, want het
bestand is groot), en filtert op borden die een rood kruis of invoegpijl
tonen. Optioneel gefilterd op één weg (bijv. "A2").

## Projectstructuur

```
core/   Pure Kotlin/JVM-module, geen Android-dependencies:
        - ndw/NdwClient.kt      HTTP-client (gzip) voor de NDW-feeds
        - ndw/MsiParser.kt      SAX-parser voor Matrixsignaalinformatie (DATEX II)
        - model/MatrixSignal.kt Bord-aspecten (rood kruis, pijl, snelheid, …)
        - model/ClosedLane.kt   LaneClosureDetector + locatie-parsing uit unit-id's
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

## Roadmap

1. **Filedetectie**: `trafficspeed.xml.gz` koppelen aan locaties, zodat de app
   weet wáár de file staat en alleen afsluitingen "verderop" toont.
2. **Locatiekoppeling**: VMS-unit-id's koppelen aan de NDW-configuratietabel
   voor exacte wegvak/hectometer-informatie in plaats van best-effort parsing.
3. **Voorspellen**: historische patronen (spitsstroken, wegwerkzaamheden uit
   `incidents.xml.gz`) gebruiken om afsluitingen te voorspellen vóór je in de
   file staat.
4. **Kaartweergave** en notificaties op je route.
