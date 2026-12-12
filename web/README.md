# Vrijbaan-webapp

De webversie van Vrijbaan: een PWA voor de telefoon in de houder, met de borden en files vóór je op jouw weg
en rijbaan. Alle verkeerslogica zit in de server (`../server`); de app stuurt zijn GPS-positie en toont het
antwoord van `/api/ahead` (~1 kB per positie). De vormgeving komt uit het prototype in
`vrijbaan-ai-studio`.

Wat de Android-app onderweg toont, toont de webapp ook: borden en files met reden, vertraging en
strookadvies, losse incidenten (ook spookrijders), open bruggen, geplande afsluitingen en de
maximumsnelheid op het bord; het Overzicht heeft daarnaast de geplande afsluitingen van rijkswegen. In
plaats van een gesproken waarschuwing geeft de webapp een toon en een trilling: bij rood binnen 1 km, bij
een afritfile en bij een te hoog trajectgemiddelde, en bij een spookrijder al binnen 10 km.

## Ontwikkelen

Start eerst de server (zie `../server/README.md`), daarna:

```bash
npm install
npm run dev        # http://localhost:5173, /api gaat door naar localhost:8000
```

Met `--host` in `vite.config.ts` is de dev-server ook vanaf je telefoon op hetzelfde netwerk bereikbaar,
maar GPS werkt in de browser alleen via `https` of op `localhost`. Gebruik op de laptop de
**ritsimulatie** (Instellingen): die rijdt een echte route af over de meetpunten van de server
(`/api/route`), dus met live borden en snelheden.

## Bouwen

```bash
npm run build      # typecheck + web/dist
```

De server serveert `web/dist` op `/` als die map bestaat; in productie is er dan maar één proces nodig.

## Opbouw

| Bestand | |
|---|---|
| `src/api.ts` | typen en aanroepen van de server-API |
| `src/hooks/usePosition.ts` | echte GPS, of de ritsimulatie over een route van de server |
| `src/hooks/useAhead.ts` | per positie `/api/ahead` opvragen (hooguit eens per 2 s, stilstaand elke 15 s) en de rijrichtingtoestand terugsturen |
| `src/views/` | de drie schermen: Onderweg, Overzicht, Instellingen |
| `src/components/MatrixSign.tsx` | de matrixborden als SVG |
