/**
 * Overzicht: landelijke files (met de afsluitingen erin of vlak verderop) en alle rijstrookafsluitingen.
 */

import React from 'react';
import { AlertTriangle, Search, ShieldAlert, X } from 'lucide-react';
import { fetchOverview, type Closure, type Overview } from '../api';
import { RoadShield } from '../components/RoadShield';
import { MatrixSign } from '../components/MatrixSign';
import { SPEED_TEXT, formatKm, formatSpeed, plannedText, speedColor } from '../format';

const REFRESH_MS = 60_000;

interface ClosureGroup {
  key: string;
  road: string;
  towards: string | null;
  near: string | null;
  km: number | null;
  closures: Closure[];
}

/** Eén regel per portaal: alle afgesloten stroken van hetzelfde bordenportaal samen. */
function groupClosures(closures: Closure[]): ClosureGroup[] {
  const groups = new Map<string, ClosureGroup>();
  for (const c of closures) {
    const key = `${c.road}|${c.carriageway}|${c.km?.toFixed(1)}`;
    const group = groups.get(key) ?? {
      key,
      road: c.road ?? '?',
      towards: c.towards,
      near: c.near?.label ?? null,
      km: c.km,
      closures: [],
    };
    group.closures.push(c);
    groups.set(key, group);
  }
  for (const group of groups.values()) group.closures.sort((a, b) => (a.lane ?? 99) - (b.lane ?? 99));
  return [...groups.values()];
}

function lanesText(closures: Closure[]): string {
  const hard = closures.filter(c => c.hard && c.lane !== null).map(c => c.lane);
  const merge = closures.filter(c => !c.hard && c.lane !== null).map(c => c.lane);
  const parts = [];
  if (hard.length) parts.push(`strook ${hard.join(', ')} dicht`);
  if (merge.length) parts.push(`invoegen op strook ${merge.join(', ')}`);
  return parts.join(' · ');
}

export const OverzichtView: React.FC = () => {
  const [query, setQuery] = React.useState('');
  const [data, setData] = React.useState<Overview | null>(null);
  const [error, setError] = React.useState<string | null>(null);

  // Een heel wegnummer (A2, N201); "A" alleen filtert niets.
  const road = /^[AN]\d{1,3}$/i.test(query.trim()) ? query.trim().toUpperCase() : '';

  React.useEffect(() => {
    let cancelled = false;
    const load = () =>
      fetchOverview(road)
        .then(result => !cancelled && (setData(result), setError(null)))
        .catch(e => !cancelled && setError(String(e?.message ?? e)));
    load();
    const timer = window.setInterval(() => document.visibilityState === 'visible' && load(), REFRESH_MS);
    return () => {
      cancelled = true;
      window.clearInterval(timer);
    };
  }, [road]);

  const groups = data ? groupClosures(data.closures) : [];

  return (
    <div className="flex-1 flex flex-col w-full max-w-xl mx-auto px-4 pt-3 pb-24 gap-4">
      <div className="relative">
        <Search className="absolute left-3.5 top-1/2 -translate-y-1/2 w-4 h-4 text-slate-400" />
        <input
          type="text"
          value={query}
          onChange={e => setQuery(e.target.value)}
          placeholder="Filter op wegnummer, bijv. A2 of N201"
          className="w-full pl-10 pr-9 py-2.5 rounded-xl bg-slate-900 border border-slate-800 text-sm text-slate-100 placeholder-slate-500 focus:outline-none focus:ring-2 focus:ring-blue-500"
        />
        {query && (
          <button onClick={() => setQuery('')} className="absolute right-3 top-1/2 -translate-y-1/2 text-slate-400 hover:text-white" aria-label="Filter wissen">
            <X className="w-4 h-4" />
          </button>
        )}
      </div>

      {error && <p className="text-xs text-rose-400 px-1">Ophalen mislukt: {error}</p>}

      <div className="grid grid-cols-2 gap-3">
        <div className="bg-slate-900 border border-slate-800 rounded-xl p-3 flex items-center justify-between">
          <div>
            <span className="text-xs text-slate-400 block font-medium">Files</span>
            <span className="text-2xl font-black text-rose-400 font-mono">{data?.jams.length ?? '–'}</span>
          </div>
          <AlertTriangle className="w-6 h-6 text-rose-500/80" />
        </div>
        <div className="bg-slate-900 border border-slate-800 rounded-xl p-3 flex items-center justify-between">
          <div>
            <span className="text-xs text-slate-400 block font-medium">Afsluitingen</span>
            <span className="text-2xl font-black text-amber-400 font-mono">{data ? groups.length : '–'}</span>
          </div>
          <ShieldAlert className="w-6 h-6 text-amber-500/80" />
        </div>
      </div>

      <section className="space-y-3">
        <h2 className="text-xs font-bold uppercase tracking-wider text-slate-400 px-1">
          Files {road ? `op de ${road}` : 'in Nederland'}
        </h2>
        {data && data.jams.length === 0 && (
          <div className="p-6 rounded-xl bg-slate-900/60 border border-slate-800 text-center text-slate-400 text-sm">Geen files.</div>
        )}
        {data?.jams.map(jam => {
          const lanes = [...new Set(jam.closures.filter(c => c.lane !== null).map(c => c.lane))].sort();
          return (
            <div key={`${jam.road}-${jam.carriageway}-${jam.km_from}`} className="bg-slate-900 border border-slate-800 rounded-2xl p-4">
              <div className="flex items-center justify-between gap-3 mb-2">
                <div className="flex items-center gap-2.5 min-w-0">
                  <RoadShield road={jam.road} size="md" />
                  <span className="text-sm font-bold text-white truncate">
                    {jam.towards ? `Richting ${jam.towards}` : jam.carriageway === '?' ? 'Rijbaan onbekend' : jam.carriageway === 'R' ? 'Rechterrijbaan' : 'Linkerrijbaan'}
                  </span>
                </div>
                <span className={`text-xl font-black font-mono ${SPEED_TEXT[speedColor(jam.average_speed_kmh)]}`}>
                  {formatSpeed(jam.average_speed_kmh)}
                </span>
              </div>
              {jam.label && <p className="text-xs text-slate-300 font-medium mb-2">{jam.label}</p>}
              <div className="flex items-center justify-between text-xs text-slate-400 pt-2 border-t border-slate-800/80 font-mono">
                <span>{jam.length_km.toFixed(1).replace('.', ',')} km</span>
                <span>
                  {formatKm(jam.km_from)} → {formatKm(jam.km_to)}
                </span>
                <span>laagste {formatSpeed(jam.min_speed_kmh)}</span>
              </div>
              {lanes.length > 0 && (
                <div className="mt-2.5 p-2 rounded-lg bg-rose-950/70 border border-rose-800/60 text-rose-300 text-xs font-semibold flex items-center gap-1.5">
                  <ShieldAlert className="w-4 h-4 shrink-0 text-rose-400" />
                  <span>Strook {lanes.join(' en ')} dicht in of na deze file</span>
                </div>
              )}
            </div>
          );
        })}
      </section>

      <section className="space-y-3 mt-2">
        <h2 className="text-xs font-bold uppercase tracking-wider text-slate-400 px-1">Rijstrookafsluitingen</h2>
        {data && groups.length === 0 && (
          <div className="p-6 rounded-xl bg-slate-900/60 border border-slate-800 text-center text-slate-400 text-sm">
            Geen afsluitingen.
          </div>
        )}
        {groups.map(group => (
          <div key={group.key} className="bg-slate-900 border border-slate-800 rounded-2xl p-4 flex items-center justify-between gap-3">
            <div className="flex-1 min-w-0">
              <div className="flex items-center gap-2 mb-1.5">
                <RoadShield road={group.road} size="sm" />
                <span className="text-xs font-bold text-white truncate">
                  {group.towards ? `Richting ${group.towards}` : 'Rijbaan onbekend'}
                </span>
              </div>
              {group.near && <p className="text-xs text-slate-300 mb-1">bij {group.near}</p>}
              <div className="flex items-center gap-2 text-xs text-slate-400 font-mono">
                {group.km !== null && <span>{formatKm(group.km)}</span>}
                <span className="text-rose-400 font-semibold">{lanesText(group.closures)}</span>
              </div>
            </div>
            <div className="flex items-center gap-1 shrink-0">
              {group.closures.slice(0, 4).map(c => (
                <MatrixSign
                  key={c.sign_id}
                  sign={{ lane: c.lane, symbol: c.hard ? 'red_cross' : c.aspect === 'closed_ahead' ? 'closed_ahead' : (c.aspect as 'merge_left' | 'merge_right') }}
                  size="sm"
                  showLaneNumber
                />
              ))}
            </div>
          </div>
        ))}
      </section>

      <section className="space-y-3 mt-2">
        <h2 className="text-xs font-bold uppercase tracking-wider text-slate-400 px-1">Gepland</h2>
        {data && !data.planned?.length && (
          <div className="p-6 rounded-xl bg-slate-900/60 border border-slate-800 text-center text-slate-400 text-sm">
            Geen rijkswegen die binnen een etmaal dichtgaan.
          </div>
        )}
        {data?.planned?.map(c => (
          <div key={`${c.road}-${c.carriageway}-${c.km_from}-${c.start}`} className="bg-slate-900 border border-slate-800 rounded-2xl p-4">
            <div className="flex items-center gap-2.5 mb-1.5 min-w-0">
              <RoadShield road={c.road} size="md" />
              <span className="text-sm font-bold text-white truncate">
                {c.towards ? `Richting ${c.towards}` : c.carriageway === 'R' ? 'Rechterrijbaan' : 'Linkerrijbaan'}
              </span>
            </div>
            {c.between && <p className="text-xs text-slate-300 font-medium mb-1.5">{c.between}</p>}
            <p className={`text-sm font-bold ${c.active ? 'text-rose-400' : 'text-amber-400'}`}>
              {plannedText(c.label, c.active, c.start, c.end)}
            </p>
            <p className="text-xs text-slate-400 font-mono mt-1">
              {formatKm(c.km_from)} → {formatKm(c.km_to)}
            </p>
          </div>
        ))}
      </section>

      <footer className="mt-6 pt-4 border-t border-slate-800 text-center text-xs text-slate-400">
        Bron: Nationaal Dataportaal Wegverkeer (opendata.ndw.nu)
      </footer>
    </div>
  );
};
