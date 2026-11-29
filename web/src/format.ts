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
