/**
 * Instellingen: locatie of simulatie, hoe ver vooruit, weergave, en hoe vers de gegevens zijn.
 */

import React from 'react';
import { Car, Compass, Database, Volume2 } from 'lucide-react';
import { fetchHealth, sessionBytes, type Health } from '../api';
import type { Settings } from '../settings';
import { SIMULATION_ROUTES } from '../hooks/usePosition';
import { PWAInstallButton } from '../components/PWAInstallButton';
import { alertAudioService } from '../alertAudio';

interface Props {
  settings: Settings;
  onSettingsChange: (patch: Partial<Settings>) => void;
}

function Toggle({ checked, onChange, label }: { checked: boolean; onChange: (v: boolean) => void; label: string }) {
  return (
    <label className="relative inline-flex items-center cursor-pointer shrink-0">
      <input type="checkbox" checked={checked} onChange={e => onChange(e.target.checked)} className="sr-only peer" aria-label={label} />
      <div className="w-11 h-6 bg-slate-800 rounded-full peer peer-checked:after:translate-x-full after:content-[''] after:absolute after:top-[2px] after:left-[2px] after:bg-white after:rounded-full after:h-5 after:w-5 after:transition-all peer-checked:bg-blue-600" />
    </label>
  );
}

function Card({ children }: { children: React.ReactNode }) {
  return <div className="bg-slate-900 border border-slate-800 rounded-2xl p-4 shadow-md space-y-3">{children}</div>;
}

const age = (seconds: number | null) => (seconds === null ? '–' : seconds < 90 ? `${seconds} s` : `${Math.round(seconds / 60)} min`);

export const InstellingenView: React.FC<Props> = ({ settings, onSettingsChange }) => {
  const [health, setHealth] = React.useState<Health | null>(null);
  const [healthError, setHealthError] = React.useState<string | null>(null);

  React.useEffect(() => {
    const load = () =>
      fetchHealth()
        .then(h => (setHealth(h), setHealthError(null)))
        .catch(e => setHealthError(String(e?.message ?? e)));
    load();
    const timer = window.setInterval(load, 10_000);
    return () => window.clearInterval(timer);
  }, []);

  return (
    <div className="flex-1 flex flex-col w-full max-w-xl mx-auto px-4 pt-3 pb-24 gap-4 text-slate-100">
      <h1 className="text-xl font-bold tracking-tight text-white px-1">Instellingen</h1>

      <Card>
        <div className="flex items-center justify-between gap-3">
          <div className="flex items-center gap-3">
            <Compass className="w-5 h-5 text-blue-400" />
            <div>
              <span className="text-sm font-semibold block">Gebruik mijn locatie</span>
              <span className="text-xs text-slate-400">Nodig om te weten op welke weg je rijdt</span>
            </div>
          </div>
          <Toggle checked={settings.useLocation} onChange={v => onSettingsChange({ useLocation: v })} label="Gebruik mijn locatie" />
        </div>
      </Card>

      <Card>
        <div className="flex items-center gap-3">
          <Car className="w-5 h-5 text-blue-400" />
          <div>
            <span className="text-sm font-semibold block">Ritsimulatie</span>
            <span className="text-xs text-slate-400">Rijdt een echte route af met live borden en snelheden</span>
          </div>
        </div>
        <select
          value={settings.simulationRoute}
          onChange={e => onSettingsChange({ simulationRoute: e.target.value })}
          className="w-full px-3 py-2 rounded-lg bg-slate-950 border border-slate-800 text-sm"
        >
          <option value="none">Uit: echte GPS</option>
          {SIMULATION_ROUTES.map(r => (
            <option key={r.id} value={r.id}>
              {r.label}
            </option>
          ))}
        </select>
      </Card>

      <Card>
        <span className="text-sm font-semibold block">Hoe ver vooruit</span>
        <div className="grid grid-cols-3 gap-2">
          {([10, 20, 30] as const).map(km => (
            <button
              key={km}
              onClick={() => onSettingsChange({ lookaheadKm: km })}
              className={`py-2 rounded-lg text-sm font-semibold border ${settings.lookaheadKm === km ? 'bg-blue-600 border-blue-500 text-white' : 'bg-slate-950 border-slate-800 text-slate-300'}`}
            >
              {km} km
            </button>
          ))}
        </div>
      </Card>

      <Card>
        <div className="flex items-center justify-between gap-3">
          <div>
            <span className="text-sm font-semibold block">Toon kilometrering</span>
            <span className="text-xs text-slate-400">Hectometrering en rijbaan in de kopkaart en tijdlijn</span>
          </div>
          <Toggle checked={settings.showPositionOnScreen} onChange={v => onSettingsChange({ showPositionOnScreen: v })} label="Toon kilometrering" />
        </div>
        <div className="flex items-center justify-between gap-3 pt-3 border-t border-slate-800">
          <div className="flex items-center gap-3">
            <Volume2 className="w-5 h-5 text-amber-400" />
            <div>
              <span className="text-sm font-semibold block">Waarschuwingstoon</span>
              <span className="text-xs text-slate-400">Bij een rood kruis of file binnen 1 km</span>
            </div>
          </div>
          <Toggle checked={settings.audioAlerts} onChange={v => onSettingsChange({ audioAlerts: v })} label="Waarschuwingstoon" />
        </div>
        {settings.audioAlerts && (
          <button onClick={() => alertAudioService.playWarningChime()} className="text-xs text-amber-400 underline underline-offset-2">
            Toon afspelen
          </button>
        )}
      </Card>

      <Card>
        <div className="flex items-center gap-3">
          <Database className="w-5 h-5 text-emerald-400" />
          <span className="text-sm font-semibold">Gegevens</span>
        </div>
        {healthError ? (
          <p className="text-xs text-rose-400">Server niet bereikbaar: {healthError}</p>
        ) : health ? (
          <dl className="grid grid-cols-2 gap-y-1 text-xs">
            <dt className="text-slate-400">Matrixborden</dt>
            <dd className="font-mono text-right">{health.signals.toLocaleString('nl-NL')} · {age(health.signals_age_seconds)} oud</dd>
            <dt className="text-slate-400">Meetpunten</dt>
            <dd className="font-mono text-right">{health.measurements.toLocaleString('nl-NL')} · {age(health.speeds_age_seconds)} oud</dd>
            <dt className="text-slate-400">Dataverbruik deze sessie</dt>
            <dd className="font-mono text-right">{(sessionBytes() / 1000).toFixed(0)} kB</dd>
            {health.last_error && (
              <>
                <dt className="text-rose-400">Laatste fout</dt>
                <dd className="text-rose-300 text-right">{health.last_error}</dd>
              </>
            )}
          </dl>
        ) : (
          <p className="text-xs text-slate-400">Laden…</p>
        )}
        <p className="text-[11px] text-slate-500">
          De server haalt de NDW-feeds elke minuut op, vlak nadat ze verschijnen; deze app krijgt per positie ongeveer 1 kB.
        </p>
      </Card>

      <PWAInstallButton />

      <p className="text-center text-xs text-slate-500">Bron: Nationaal Dataportaal Wegverkeer (opendata.ndw.nu)</p>
    </div>
  );
};
