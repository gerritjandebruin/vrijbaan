import { useEffect, useRef, useState } from 'react';
import type { SectionControl } from '../api';

/**
 * Hoe je ervoor staat in de sectie van een trajectcontrole waar je in rijdt. Het OM middelt per sectie,
 * dus alles gaat over de huidige sectie. Zelfde berekening als SectionTracker in de Android-app.
 */
export interface SectionProgress {
  section: SectionControl;
  limitKmh: number | null;
  sectionLengthKm: number;
  sectionRemainingKm: number;
  fraction: number;
  /** Of de meting bij het begin van de sectie begon (anders: sinds de eerste keer dat hij hem zag). */
  fromStart: boolean;
  startedAt: number;
  averageKmh: number | null;
  /** Hoe hard je gemiddeld nog mag tot het eind; kan hoger zijn dan het bord na langzaam rijden. */
  allowedKmh: number | null;
  /** Je reed al zo langzaam dat het gemiddelde niet meer boven het maximum kan komen. */
  unlimited: boolean;
  measuredKm: number;
  measuredTotalKm: number;
  elapsedSeconds: number;
  /** Hoe lang het gemeten stuk plus de rest minstens moet duren. */
  minTotalSeconds: number | null;
  distanceFraction: number;
  /** Verstreken tijd als deel van de minimale tijd; vóór de afstandsbalk = onder het maximum. */
  timeFraction: number | null;
  /** Hoe lang je minstens nog onderweg moet zijn tot het eind van de sectie, nu. */
  minRemainingSeconds: number | null;
}

const START_TOLERANCE_KM = 0.3;
const MIN_KM = 0.2;
const MIN_SECONDS = 8;

export function useSectionProgress(sections: SectionControl[] | undefined): SectionProgress | null {
  const start = useRef<{ id: number; at: number; remainingKm: number; fromStart: boolean } | null>(null);
  const [now, setNow] = useState(() => Date.now());

  const here = sections?.find(s => s.is_here);
  const remaining = here?.section_until_km ?? null;
  const length = here?.section_length_km ?? null;

  // De minimale resttijd telt per seconde door, ook tussen twee antwoorden van de server.
  useEffect(() => {
    if (!here) return;
    const id = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(id);
  }, [here]);

  if (!here || remaining === null || length === null || length <= 0) {
    start.current = null;
    return null;
  }
  const sectionId = here.section_osm_id ?? here.osm_id;
  if (start.current?.id !== sectionId) {
    const fromStart = length - remaining <= START_TOLERANCE_KM;
    start.current = { id: sectionId, at: Date.now(), remainingKm: fromStart ? length : remaining, fromStart };
  }
  const s = start.current;
  const measuredKm = Math.max(0, s.remainingKm - remaining);
  const measuredSeconds = Math.max(0, (now - s.at) / 1000);
  const averageKmh = measuredKm >= MIN_KM && measuredSeconds >= MIN_SECONDS ? (measuredKm / measuredSeconds) * 3600 : null;

  const limit = here.max_speed_kmh;
  let allowedKmh: number | null = null;
  let minRemainingSeconds: number | null = null;
  let minTotalSeconds: number | null = null;
  let unlimited = false;
  if (limit) {
    minTotalSeconds = ((measuredKm + remaining) / limit) * 3600;
    const budget = minTotalSeconds - measuredSeconds;
    minRemainingSeconds = Math.max(0, budget);
    if (budget <= 0 || remaining <= 0) unlimited = true;
    else allowedKmh = (remaining / budget) * 3600;
  }
  const measuredTotalKm = measuredKm + remaining;
  return {
    section: here,
    limitKmh: limit,
    sectionLengthKm: length,
    sectionRemainingKm: remaining,
    fraction: Math.min(1, Math.max(0, 1 - remaining / length)),
    fromStart: s.fromStart,
    startedAt: s.at,
    averageKmh,
    allowedKmh,
    unlimited,
    measuredKm,
    measuredTotalKm,
    elapsedSeconds: measuredSeconds,
    minTotalSeconds,
    distanceFraction: measuredTotalKm > 0 ? Math.min(1, measuredKm / measuredTotalKm) : 0,
    timeFraction: minTotalSeconds ? Math.min(1, measuredSeconds / minTotalSeconds) : null,
    minRemainingSeconds,
  };
}

/**
 * Vanaf welke gemeten (gemiddelde) snelheid het OM een boete geeft: eerst een meetcorrectie (3 km/u tot
 * en met 100, daarboven 3 procent naar boven afgerond), dan pas vanaf 4 km/u te hard. 80 → 87, 100 → 108,
 * 130 → 139. Bron: om.nl, "Marges en meetcorrecties". Geen extra ruimte: harder dan het bord blijft te hard.
 */
export function fineThresholdKmh(limit: number): number {
  for (let measured = limit; ; measured++) {
    const correction = measured <= 100 ? 3 : Math.ceil(measured * 0.03);
    if (measured - correction >= limit + 4) return measured;
  }
}

export function formatDuration(seconds: number): string {
  const total = Math.floor(seconds);
  const h = Math.floor(total / 3600);
  const m = Math.floor((total % 3600) / 60);
  const sec = String(total % 60).padStart(2, '0');
  return h > 0 ? `${h}:${String(m).padStart(2, '0')}:${sec}` : `${m}:${sec}`;
}
