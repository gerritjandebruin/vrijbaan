/**
 * Onderweg: wat ligt er vóór je, op jouw weg en rijbaan. Rustig en zonder kaart.
 */

import React from 'react';
import { CheckCircle2, MapPinOff, Navigation, Pause, Play, RotateCcw, Loader2 } from 'lucide-react';
import type { Ahead, AheadItem, OnRoad } from '../api';
import type { Settings } from '../settings';
import type { PermissionState, usePosition } from '../hooks/usePosition';
import { RoadShield } from '../components/RoadShield';
import { GantryRow, MatrixSign } from '../components/MatrixSign';
import { LaneSpeeds } from '../components/LaneSpeeds';
import { SectionControlBanner } from '../components/SectionControlBanner';
import { alertAudioService } from '../alertAudio';
import { SPEED_BG, formatDistance, formatKm, formatSpeed, speedColor, toSign } from '../format';

type Simulation = NonNullable<ReturnType<typeof usePosition>['simulation']>;

interface Props {
  ahead: Ahead | null;
  settings: Settings;
  onSettingsChange: (patch: Partial<Settings>) => void;
  permission: PermissionState;
  onRequestLocation: () => void;
  simulation: Simulation | null;
}

type Dot = 'red' | 'orange' | 'green' | 'gray';

function dotFor(item: AheadItem): Dot {
  if (item.type === 'slow') return item.level === 'jam' ? 'red' : 'orange';
  if (item.has_closure) return 'red';
  if (item.speed_limit_kmh !== null && item.speed_limit_kmh <= 70) return 'orange';
  return 'gray';
}

const DOT_CLASS: Record<Dot, string> = {
  red: 'bg-rose-500 ring-rose-950',
  orange: 'bg-amber-500 ring-amber-950',
  green: 'bg-emerald-500 ring-emerald-950',
  gray: 'bg-slate-500 ring-slate-900',
};

const itemId = (item: AheadItem) => `${item.type}-${item.km.toFixed(1)}`;

function Centered({ icon, title, children }: { icon: React.ReactNode; title: string; children?: React.ReactNode }) {
  return (
    <div className="flex-1 flex flex-col items-center justify-center p-6 text-center max-w-md mx-auto">
      <div className="w-16 h-16 rounded-2xl bg-slate-900 border border-slate-800 flex items-center justify-center mb-4 text-slate-400">
        {icon}
      </div>
      <h2 className="text-xl font-bold text-slate-100 mb-2">{title}</h2>
      {children}
    </div>
  );
}

function SimulationBar({ simulation }: { simulation: Simulation }) {
  return (
    <div className="bg-slate-900/90 border border-slate-800 rounded-xl px-3 py-2 text-xs text-slate-300 flex items-center gap-3 shadow-sm">
      <div className="flex items-center gap-1.5 shrink-0">
        <span className="w-2 h-2 rounded-full bg-blue-400 animate-pulse" />
        <span className="font-semibold text-blue-400">{simulation.route.road} simulatie</span>
      </div>
      <input
        type="range"
        min={0}
        max={simulation.lengthKm || 1}
        step={0.1}
        value={simulation.travelledKm}
        onChange={e => simulation.seek(parseFloat(e.target.value))}
        className="flex-1 accent-blue-500 cursor-pointer h-1"
        aria-label="Positie in de rit"
      />
      <span className="font-mono text-[10px] text-slate-400 w-14 text-right">
        {simulation.km !== null ? formatKm(simulation.km) : '…'}
      </span>
      <button
        onClick={simulation.togglePlaying}
        className="p-1 rounded bg-slate-800 hover:bg-slate-700 text-white transition"
        title={simulation.playing ? 'Pauzeren' : 'Rijden'}
      >
        {simulation.playing ? <Pause className="w-3.5 h-3.5" /> : <Play className="w-3.5 h-3.5" />}
      </button>
      <button
        onClick={() => simulation.seek(0)}
        className="p-1 rounded bg-slate-800 hover:bg-slate-700 text-slate-300 transition"
        title="Opnieuw beginnen"
      >
        <RotateCcw className="w-3.5 h-3.5" />
      </button>
    </div>
  );
}

function SpeedProfile({ ahead }: { ahead: OnRoad }) {
  if (!ahead.profile.some(b => b.average_speed_kmh !== null)) return null;
  return (
    <div>
      <div className="flex gap-0.5 h-2 rounded overflow-hidden">
        {ahead.profile.map(bucket => (
          <div
            key={bucket.from_km}
            className={`flex-1 ${SPEED_BG[speedColor(bucket.average_speed_kmh)]}`}
            title={`${bucket.from_km}-${bucket.to_km} km: ${formatSpeed(bucket.average_speed_kmh)}`}
          />
        ))}
      </div>
      <div className="flex justify-between text-[10px] text-slate-500 font-mono mt-1">
        <span>nu</span>
        <span>{ahead.lookahead_km / 2} km</span>
        <span>{ahead.lookahead_km} km</span>
      </div>
    </div>
  );
}

export const OnderwegView: React.FC<Props> = ({
  ahead,
  settings,
  onSettingsChange,
  permission,
  onRequestLocation,
  simulation,
}) => {
  const onRoad = ahead?.status === 'on_road' ? ahead : null;

  React.useEffect(() => {
    if (!onRoad) return;
    alertAudioService.checkAndTriggerApproachingAlert(
      onRoad.items.map(item => ({ id: itemId(item), distanceMeters: item.distance_km * 1000, dotColor: dotFor(item) })),
      settings.audioAlerts,
    );
  }, [onRoad, settings.audioAlerts]);

  const startSimulation = () => onSettingsChange({ simulationRoute: 'a2_utrecht' });

  if (!settings.useLocation) {
    return (
      <Centered icon={<MapPinOff className="w-8 h-8" />} title="Locatie staat uit">
        <p className="text-sm text-slate-400 mb-6">
          Vrijbaan heeft je positie nodig om te bepalen op welke weg, kilometer en rijbaan je rijdt.
        </p>
        <button
          onClick={() => onSettingsChange({ useLocation: true })}
          className="px-5 py-2.5 rounded-xl bg-blue-600 hover:bg-blue-500 text-white font-semibold text-sm"
        >
          Locatie aanzetten
        </button>
      </Centered>
    );
  }

  if (!simulation && permission === 'denied') {
    return (
      <Centered icon={<MapPinOff className="w-8 h-8 text-rose-400" />} title="Locatietoegang geweigerd">
        <p className="text-sm text-slate-400 mb-6">
          Geef Vrijbaan toestemming voor locatie, of start een ritsimulatie om de app te testen.
        </p>
        <div className="flex flex-col gap-3 w-full">
          <button onClick={onRequestLocation} className="w-full px-5 py-2.5 rounded-xl bg-blue-600 text-white font-semibold text-sm">
            Opnieuw proberen
          </button>
          <button onClick={startSimulation} className="w-full px-5 py-2.5 rounded-xl bg-slate-800 border border-slate-700 text-slate-200 text-sm">
            Start A2-ritsimulatie
          </button>
        </div>
      </Centered>
    );
  }

  const header = simulation && (
    <div className="w-full max-w-lg mx-auto px-3.5 pt-2">
      <SimulationBar simulation={simulation} />
      {simulation.error && <p className="text-xs text-amber-400 mt-2 px-1">{simulation.error}</p>}
    </div>
  );

  if (!ahead || ahead.status === 'awaiting_data') {
    return (
      <>
        {header}
        <Centered icon={<Loader2 className="w-8 h-8 animate-spin text-blue-400" />} title="Gegevens laden">
          <p className="text-sm text-slate-400">
            {ahead ? 'De server haalt de NDW-gegevens op; dat duurt na het starten even.' : 'Positie bepalen…'}
          </p>
        </Centered>
      </>
    );
  }

  if (!onRoad) {
    // Op een N-weg zonder meetlussen kan je toch in een trajectcontrole rijden.
    if (ahead.section_controls?.length) {
      return (
        <>
          {header}
          <div className="w-full max-w-lg mx-auto px-3.5 pt-2">
            <SectionControlBanner sections={ahead.section_controls} />
          </div>
        </>
      );
    }
    return (
      <>
        {header}
        <Centered icon={<Navigation className="w-8 h-8 animate-pulse text-blue-400" />} title="Geen snelweg in de buurt">
          <p className="text-sm text-slate-400 mb-6">
            Vrijbaan werkt zodra je binnen 100 meter van een weg met meetlussen rijdt.
          </p>
          {!simulation && (
            <button onClick={startSimulation} className="w-full py-2.5 px-4 rounded-lg bg-blue-600 text-white font-semibold text-xs">
              Start een gesimuleerde rit op de A2
            </button>
          )}
        </Centered>
      </>
    );
  }

  const { position, place } = onRoad;
  return (
    <>
      {header}
      <div className="flex-1 flex flex-col w-full max-w-lg mx-auto px-3.5 pt-2 pb-24 gap-3">
        {/* Kopkaart */}
        <div className="w-full bg-slate-900 border border-slate-800/80 rounded-2xl p-4 shadow-md flex items-center justify-between gap-4">
          <div className="flex-1 min-w-0">
            <div className="flex items-center gap-2.5 mb-1">
              <RoadShield road={position.road} size="lg" />
              <h1 className="text-xl font-black text-white tracking-tight truncate">
                {place.towards ? `Richting ${place.towards}` : position.carriageway === 'R' ? 'Rechterrijbaan' : position.carriageway === 'L' ? 'Linkerrijbaan' : position.road}
              </h1>
            </div>
            {place.label && <p className="text-xs text-slate-400 truncate">{place.label}</p>}
            <p className="text-xs text-slate-400 mt-1">
              Gemeten <span className="font-mono font-semibold text-slate-200">{formatSpeed(onRoad.speed_here_kmh)}</span>
              {settings.showPositionOnScreen && (
                <span className="font-mono text-blue-400 ml-2">
                  {formatKm(position.km)} {position.carriageway === '?' ? '' : position.carriageway === 'R' ? 'Re' : 'Li'}
                </span>
              )}
            </p>
            {onRoad.lane_speeds_here && onRoad.lane_speeds_here.length > 1 && (
              <div className="mt-1.5">
                <LaneSpeeds lanes={onRoad.lane_speeds_here} size="xs" />
              </div>
            )}
          </div>
          <div className="shrink-0 flex flex-col items-center">
            <span className="text-[10px] uppercase font-bold text-slate-400 mb-1 tracking-wider">Bord</span>
            {onRoad.sign_here_kmh ? (
              <MatrixSign sign={{ lane: null, symbol: 'speed', speed: onRoad.sign_here_kmh }} size="md" />
            ) : (
              <div className="w-[58px] h-[58px] rounded-lg bg-black border border-slate-800 flex items-center justify-center text-slate-600 font-mono text-xl font-bold">
                –
              </div>
            )}
          </div>
        </div>

        {onRoad.direction_known && <SectionControlBanner sections={onRoad.section_controls} />}

        {/* Tijdlijn */}
        <div className="w-full bg-slate-900 border border-slate-800/80 rounded-2xl p-4 shadow-md flex-1">
          {!onRoad.direction_known ? (
            <div className="py-8 text-center text-slate-400">
              <p className="text-base font-bold text-slate-200 mb-1">Rijrichting nog onbekend</p>
              <p className="text-xs max-w-xs mx-auto">
                Na zo'n 300 meter rijden weet Vrijbaan of je op de linker- of rechterrijbaan rijdt.
              </p>
            </div>
          ) : (
            <div className="space-y-5">
              <SpeedProfile ahead={onRoad} />
              {onRoad.items.length === 0 ? (
                <div className="flex items-center gap-2 p-3 rounded-xl bg-emerald-950/40 border border-emerald-800/40 text-emerald-300">
                  <CheckCircle2 className="w-5 h-5 text-emerald-400 shrink-0" />
                  <div>
                    <span className="text-sm font-bold block">Vrije baan</span>
                    <span className="text-xs text-emerald-400/80">
                      Geen matrixborden of file in de komende {onRoad.lookahead_km} km
                    </span>
                  </div>
                </div>
              ) : (
                <div className="relative pl-6 space-y-6 before:absolute before:left-2.5 before:top-3 before:bottom-3 before:w-0.5 before:bg-slate-800/80">
                  {onRoad.items.map(item => (
                    <div key={itemId(item)} className="relative flex items-start gap-3.5">
                      <div className={`absolute -left-6 top-1.5 w-3 h-3 rounded-full ring-4 ${DOT_CLASS[dotFor(item)]} z-10`} />
                      <div className="w-16 shrink-0 pt-0.5">
                        <span className="text-xs font-black text-slate-200 font-mono block">
                          {item.type === 'slow' && item.is_here ? 'Hier' : formatDistance(item.distance_km)}
                        </span>
                        {settings.showPositionOnScreen && (
                          <span className="text-[10px] text-slate-500 font-mono block">{formatKm(item.km)}</span>
                        )}
                      </div>
                      <div className="flex-1 min-w-0">
                        {item.type === 'gantry' ? (
                          <div>
                            <GantryRow signs={item.lanes.map(toSign)} />
                            {item.gantry_count > 1 && (
                              <div className="text-xs text-slate-400 mt-1 font-mono">
                                {item.gantry_count} portalen, t/m {formatDistance(item.until_distance_km)}
                              </div>
                            )}
                          </div>
                        ) : (
                          <div
                            className={`p-3 rounded-xl bg-slate-950 border ${item.level === 'jam' ? 'border-rose-900/50' : 'border-amber-900/50'}`}
                          >
                            <p className={`text-sm font-bold tracking-tight mb-0.5 ${item.level === 'jam' ? 'text-rose-300' : 'text-amber-300'}`}>
                              {item.level === 'jam' ? 'File' : 'Langzaam verkeer'} over{' '}
                              {formatDistance(item.until_distance_km - item.distance_km).replace('Hier', '50 m')}
                            </p>
                            <p className="text-xs text-slate-400">
                              gemiddeld {formatSpeed(item.average_speed_kmh)}, laagste {formatSpeed(item.min_speed_kmh)}
                            </p>
                            {item.lanes && item.lanes.length > 1 && (
                              <div className="mt-2">
                                <LaneSpeeds lanes={item.lanes} />
                              </div>
                            )}
                          </div>
                        )}
                      </div>
                    </div>
                  ))}
                </div>
              )}
            </div>
          )}
        </div>
      </div>
    </>
  );
};
