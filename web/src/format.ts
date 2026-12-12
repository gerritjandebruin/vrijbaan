/** Nederlandse notatie en verkeerskleuren. */

import type { Aspect, Lane } from './api';

/** 58.3 → "km 58,3" */
export function formatKm(km: number): string {
  return `km ${km.toFixed(1).replace('.', ',')}`;
}

/** Onder 1 km in meters afgerond op 50 m, daarboven in km met één decimaal; vlakbij "Hier". */
export function formatDistance(km: number): string {
  const meters = km * 1000;
  if (meters <= 25) return 'Hier';
  if (meters < 1000) return `${Math.max(50, Math.round(meters / 50) * 50)} m`;
  return `${(meters / 1000).toFixed(1).replace('.', ',')} km`;
}

export function formatSpeed(speed: number | null | undefined): string {
  return speed === null || speed === undefined || Number.isNaN(speed) ? '–' : `${Math.round(speed)} km/u`;
}

export function formatClock(epochSeconds: number): string {
  return new Date(epochSeconds * 1000).toLocaleTimeString('nl-NL', { hour: '2-digit', minute: '2-digit' });
}

/** "+6 min", of null onder de minuut. */
export function formatDelay(minutes: number | undefined): string | null {
  const rounded = Math.round(minutes ?? 0);
  return rounded >= 1 ? `+${rounded} min` : null;
}

/** "21:00" vandaag, "za 21:00" binnen een week, anders "18 jan 12:00". */
export function formatDayTime(epochSeconds: number, now: Date = new Date()): string {
  const moment = new Date(epochSeconds * 1000);
  const time = formatClock(epochSeconds);
  const startOfDay = (d: Date) => new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime();
  const days = Math.round((startOfDay(moment) - startOfDay(now)) / 86_400_000);
  if (days === 0) return time;
  if (Math.abs(days) <= 6) return `${['zo', 'ma', 'di', 'wo', 'do', 'vr', 'za'][moment.getDay()]} ${time}`;
  const months = ['jan', 'feb', 'mrt', 'apr', 'mei', 'jun', 'jul', 'aug', 'sep', 'okt', 'nov', 'dec'];
  return `${moment.getDate()} ${months[moment.getMonth()]} ${time}`;
}

/** "Rijbaan dicht tot 05:00", "Weg dicht za 21:00–zo 05:00", of alleen "Rijbaan dicht". */
export function plannedText(label: string, active: boolean, start: number | null, end: number | null): string {
  const what = label.charAt(0).toUpperCase() + label.slice(1);
  if (active && end !== null) return `${what} tot ${formatDayTime(end)}`;
  if (!active && start !== null && end !== null) return `${what} ${formatDayTime(start)}–${formatDayTime(end)}`;
  if (!active && start !== null) return `${what} vanaf ${formatDayTime(start)}`;
  return what;
}

/** Welke kant vaststaat als de andere doorrijdt; zelfde regel als LaneAdvice in de Android-app. */
export function laneAdvice(lanes: { lane: number; average_speed_kmh: number }[] | undefined): string | null {
  if (!lanes || lanes.length < 2) return null;
  const sorted = [...lanes].sort((a, b) => a.lane - b.lane);
  const jammed = sorted.map(l => l.average_speed_kmh < 50);
  const count = jammed.filter(Boolean).length;
  if (count === 0 || count === jammed.length) return null;
  const run = (xs: boolean[]) => {
    let n = 0;
    while (n < xs.length && xs[n]) n++;
    return n;
  };
  const side = (right: boolean) =>
    `${right ? 'Rechter' : 'Linker'}${count === 1 ? 'strook' : 'stroken'} vast, ${right ? 'links' : 'rechts'} rijdt door`;
  if (run([...jammed].reverse()) === count && sorted[0].average_speed_kmh >= 60) return side(true);
  if (run(jammed) === count && sorted[sorted.length - 1].average_speed_kmh >= 60) return side(false);
  return null;
}

export type SpeedColor = 'red' | 'orange' | 'green' | 'gray';

/** Rood onder 50 km/u, oranje tot 80, groen daarboven, grijs zonder meting. */
export function speedColor(speed: number | null | undefined): SpeedColor {
  if (speed === null || speed === undefined || Number.isNaN(speed)) return 'gray';
  if (speed < 50) return 'red';
  if (speed < 80) return 'orange';
  return 'green';
}

export const SPEED_TEXT: Record<SpeedColor, string> = {
  red: 'text-rose-400',
  orange: 'text-amber-400',
  green: 'text-emerald-400',
  gray: 'text-slate-400',
};

export const SPEED_BG: Record<SpeedColor, string> = {
  red: 'bg-rose-500',
  orange: 'bg-amber-500',
  green: 'bg-emerald-500',
  gray: 'bg-slate-700',
};

/** Wat er op een bord getekend wordt. */
export type SignSymbol =
  | 'speed'
  | 'red_cross'
  | 'merge_left'
  | 'merge_right'
  | 'closed_ahead'
  | 'lane_open'
  | 'end_restriction'
  | 'blank';

export interface Sign {
  lane: number | null;
  symbol: SignSymbol;
  speed?: number;
}

const SYMBOLS: Record<Aspect, SignSymbol> = {
  red_cross: 'red_cross',
  merge_left: 'merge_left',
  merge_right: 'merge_right',
  closed_ahead: 'closed_ahead',
  speed_limit: 'speed',
  lane_open: 'lane_open',
  end_of_restrictions: 'end_restriction',
  blank: 'blank',
  unknown: 'blank',
};

export function toSign(lane: Lane): Sign {
  const symbol = SYMBOLS[lane.aspect];
  if (symbol === 'speed' && !lane.speed_limit_kmh) return { lane: lane.lane, symbol: 'blank' };
  return { lane: lane.lane, symbol, speed: lane.speed_limit_kmh ?? undefined };
}

export const CLOSURE_ASPECTS: Aspect[] = ['red_cross', 'merge_left', 'merge_right', 'closed_ahead'];
