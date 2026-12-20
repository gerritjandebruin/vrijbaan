# Vrijbaan voor iPhone

Native SwiftUI-app, client van dezelfde Vrijbaan-server als de Android-app en de webapp. Wat erin zit:

- **Onderweg**: weg en richting, maximumsnelheid, snelheidsbalk over 10/20/30 km en de tijdlijn met
  matrixborden, files (per strook), ongevallen, spookrijders, bruggen, geplande afsluitingen en
  trajectcontroles (met "mag nog", gemiddelde en minimale tijd);
- **waarschuwingen** met stem (muziek gaat even zachter) en melding, ook met het scherm uit of een
  navigatie-app in beeld; dezelfde regels als de Android-app;
- **Live Activity** op het vergrendelscherm en in het Dynamic Island: wat er het eerst vóór je ligt.
  Vanaf iOS 26 verschijnt die vanzelf ook op CarPlay;
- **Overzicht** (landelijk, met wegfilter), **Instellingen**, **demo-modus** (vier routes) en **feedback**.

Niet in deze versie: pushberichten en een echte CarPlay-app. Daarvoor is een betaald Apple
Developer-account nodig.

## Installeren op een iPhone (gratis Apple-account)

Nodig: een Mac met [Xcode](https://apps.apple.com/app/xcode/id497799835) (gratis), een Apple ID en een
USB-kabel. De app werkt daarna **7 dagen**; dan stap 5 tot en met 7 herhalen (je instellingen blijven
staan).

1. Haal de code op: `git clone https://github.com/gerritjandebruin/vrijbaan.git` (of download de zip via
   de groene knop *Code* op GitHub).
2. Open `ios/Vrijbaan.xcodeproj` in Xcode.
3. Xcode → *Settings* → *Accounts* → **+** → *Apple ID*, en log in.
4. Klik links op het blauwe project *Vrijbaan*, kies onder *Targets* eerst **Vrijbaan** en dan
   **VrijbaanWidget**, en kies bij allebei onder *Signing & Capabilities* je **Personal Team**.
   Klaagt Xcode dat de bundle-id al bestaat, verander dan in `ios/Config/Signing.xcconfig` de regel
   `VRIJBAAN_BUNDLE_ID = nl.vrijbaan.ios` in iets eigens, bijvoorbeeld `nl.jouwnaam.vrijbaan`.
5. Sluit de iPhone aan met de kabel, ontgrendel hem en tik op *Vertrouw*. Zet op de iPhone
   *Instellingen → Privacy en beveiliging → Ontwikkelaarsmodus* aan (de iPhone herstart).
6. Kies bovenin Xcode de iPhone als bestemming en druk op ▶ (Run).
7. De eerste keer: op de iPhone *Instellingen → Algemeen → VPN en apparaatbeheer* → je Apple ID →
   *Vertrouw*. Open daarna Vrijbaan.

Sta bij het openen locatie toe (*Bij gebruik van app* met *Nauwkeurige locatie* aan) en meldingen. De app
rijdt dan ook op de achtergrond mee; bovenin zie je dan het blauwe locatiesymbool.

## Ontwikkelen

Het Xcode-project komt uit `project.yml` ([XcodeGen](https://github.com/yonaskolb/XcodeGen)). Na het
toevoegen van een bestand: `brew install xcodegen && xcodegen` in deze map. De workflow
`.github/workflows/ios.yml` bouwt en test de app bij elke wijziging op een Mac van GitHub, zonder
ondertekenen, en zet er het versienummer van de server in.

De logica is één-op-één overgenomen van de Android-app (`app/src/main/java/nl/vrijbaan/`); de tests
gebruiken dezelfde echte serverantwoorden (`app/src/test/resources`). Een wijziging in de regels voor
waarschuwingen of trajectcontroles hoort dus in beide apps.
