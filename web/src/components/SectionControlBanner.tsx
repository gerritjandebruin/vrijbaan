import React from 'react';
import { Gauge } from 'lucide-react';
import { alertAudioService } from '../alertAudio';
import type { SectionControl } from '../api';
import { formatDistance } from '../format';
import { fineThresholdKmh, formatDuration, useSectionProgress } from '../hooks/useSectionProgress';
import { MatrixSign } from './MatrixSign';

function color(value: number | null, limit: number | null, margin: number): string {
  if (value === null || limit === null) return 'text-slate-400';
  if (value > limit) return 'text-rose-400';
  if (value > limit - margin) return 'text-amber-400';
  return 'text-emerald-400';
}

function allowedColor(allowed: number | null, limit: number | null, unlimited: boolean): string {
  if (unlimited) return 'text-emerald-400';
  if (allowed === null || limit === null) return 'text-slate-400';
  if (allowed < limit - 10) return 'text-rose-400';
  if (allowed < limit) return 'text-amber-400';
  return 'text-emerald-400';
}

/** Volgens het OM staat een trajectcontrole uit zodra de matrixborden een afwijkende snelheid tonen. */
function MatrixNotice({ speeds }: { speeds?: number[] }) {
  if (!speeds?.length) return null;
  return (
    <p className="text-xs font-semibold text-amber-300">
      Matrixborden tonen {speeds.join(' en ')} km/u: de trajectcontrole staat dan waarschijnlijk uit. Het bord geldt.
    </p>
  );
}

function Bar({ label, fraction, barClass, value }: { label: string; fraction: number; barClass: string; value: string }) {
  return (
    <div className="flex items-center gap-2">
      <span className="w-16 shrink-0 text-[10px] uppercase tracking-wider font-bold text-slate-400">{label}</span>
      <div className="flex-1 h-2.5 rounded-full bg-slate-800 overflow-hidden">
        <div className={`h-full rounded-full ${barClass} transition-all duration-700`} style={{ width: `${Math.max(2, fraction * 100)}%` }} />
      </div>
      <span className="w-24 shrink-0 text-right text-xs font-mono text-slate-200">{value}</span>
    </div>
  );
}

function Stat({ label, value, unit, className }: { label: string; value: string; unit?: string; className: string }) {
  return (
    <div className="flex-1 min-w-0">
      <div className="text-[10px] uppercase tracking-wider font-bold text-slate-400">{label}</div>
      <div className="flex items-baseline gap-1">
        <span className={`text-3xl font-black font-mono ${className}`}>{value}</span>
        {unit && <span className="text-[10px] text-slate-400">{unit}</span>}
      </div>
    </div>
  );
}

/**
 * Trajectcontrole. Vóór je: hoe ver tot het begin. Erin: voortgang door de sectie, je gemiddelde, hoe
 * hard je gemiddeld nog mag en hoe lang je minstens nog onderweg moet zijn (telt per seconde door).
 */
export function SectionControlBanner({ sections, audioAlerts = false }: { sections?: SectionControl[]; audioAlerts?: boolean }) {
  const progress = useSectionProgress(sections);
  const section = sections?.[0];

  // Eén toon als het gemiddelde boven het maximum komt (na minstens 1 km gemeten); zakt het weer
  // 2 km/u onder het maximum, dan mag hij opnieuw. Zelfde regel als SectionSpeedWarning in de app.
  const tooFastId = progress ? `section-too-fast-${progress.section.section_osm_id ?? progress.section.osm_id}` : null;
  const average = progress?.averageKmh ?? null;
  const limitNow = progress?.limitKmh ?? null;
  const measured = progress?.measuredKm ?? 0;
  const matrixOff = Boolean(progress?.section.matrix_speeds_kmh?.length);
  React.useEffect(() => {
    if (!tooFastId || average === null || limitNow === null || matrixOff || measured < 1) return;
    if (average < limitNow - 2) alertAudioService.forget(tooFastId);
    else if (Math.round(average) > limitNow) alertAudioService.chimeOnce(tooFastId, audioAlerts);
  }, [tooFastId, average, limitNow, measured, matrixOff, audioAlerts]);
  if (!section) return null;

  if (!progress) {
    return (
      <div className="w-full flex items-center gap-3 rounded-2xl border border-sky-800/60 bg-sky-950/50 px-4 py-3 text-sky-100">
        <Gauge className="w-5 h-5 text-sky-300 shrink-0" />
        <div className="min-w-0 flex-1">
          <p className="text-sm font-bold">
            {section.is_here
              ? `Trajectcontrole, nog ${formatDistance(section.until_distance_km)}`
              : `Trajectcontrole over ${formatDistance(section.distance_km)}`}
          </p>
          <p className="text-xs text-sky-300/80 truncate">
            {section.name} · {formatDistance(section.length_km)}
          </p>
          {section.max_speed_note && <p className="text-xs text-sky-300/80">Maximum: {section.max_speed_note}</p>}
          <MatrixNotice speeds={section.matrix_speeds_kmh} />
          <p className="text-[10px] text-sky-400/60">Trajecten: {section.source}</p>
        </div>
        {section.max_speed_kmh !== null && (
          <MatrixSign sign={{ lane: null, symbol: 'speed', speed: section.max_speed_kmh }} size="md" />
        )}
      </div>
    );
  }

  const limit = progress.limitKmh;
  const avg = progress.averageKmh;
  const timeAhead = progress.timeFraction !== null && progress.timeFraction + 0.005 >= progress.distanceFraction;
  const started = new Date(progress.startedAt).toLocaleTimeString('nl-NL', { hour: '2-digit', minute: '2-digit' });
  return (
    <div className="w-full rounded-2xl border border-sky-800/60 bg-slate-900 p-4 text-slate-100 shadow-md">
      <div className="flex items-start gap-3">
        <div className="min-w-0 flex-1">
          <div className="text-[10px] uppercase tracking-wider font-bold text-sky-300">Trajectcontrole</div>
          <div className="text-base font-bold truncate">{section.name}</div>
          <div className="text-xs text-slate-400">
            Deze sectie nog {formatDistance(progress.sectionRemainingKm)} · traject nog{' '}
            {formatDistance(section.until_distance_km)}
          </div>
        </div>
        {limit !== null && <MatrixSign sign={{ lane: null, symbol: 'speed', speed: limit }} size="md" />}
      </div>

      {section.matrix_speeds_kmh?.length ? (
        <div className="mt-2">
          <MatrixNotice speeds={section.matrix_speeds_kmh} />
        </div>
      ) : null}

      <div className="my-3 space-y-2">
        <Bar
          label="Afstand"
          fraction={progress.distanceFraction}
          barClass="bg-sky-500"
          value={`${formatDistance(progress.measuredKm)} / ${formatDistance(progress.measuredTotalKm)}`}
        />
        {progress.timeFraction !== null && progress.minTotalSeconds !== null && (
          <Bar
            label="Tijd"
            fraction={progress.timeFraction}
            barClass={timeAhead ? 'bg-emerald-500' : 'bg-rose-500'}
            value={`${formatDuration(progress.elapsedSeconds)} / ${formatDuration(progress.minTotalSeconds)}`}
          />
        )}
      </div>

      <div className="flex gap-3">
        <Stat label="Gemiddeld" value={avg === null ? '–' : String(Math.round(avg))} unit="km/u" className={color(avg, limit, 3)} />
        <Stat
          label="Mag nog"
          value={progress.unlimited ? 'vrij' : progress.allowedKmh === null ? '–' : String(Math.round(progress.allowedKmh))}
          unit={progress.unlimited ? undefined : 'km/u gem.'}
          className={allowedColor(progress.allowedKmh, limit, progress.unlimited)}
        />
        <Stat
          label="Minimaal nog"
          value={progress.minRemainingSeconds === null ? '–' : formatDuration(progress.minRemainingSeconds)}
          className="text-slate-100"
        />
      </div>

      <div className="mt-2 space-y-0.5 text-xs text-slate-400">
        {avg !== null && limit !== null && avg > limit && (
          <p className="text-rose-400">Te snel: rijd rustiger tot het gemiddelde weer onder de {limit} zakt.</p>
        )}
        {limit !== null && (
          <p className={avg !== null && avg >= fineThresholdKmh(limit) ? 'text-rose-400' : undefined}>
            Boete pas vanaf gemiddeld {fineThresholdKmh(limit)} gemeten (marge OM)
            {avg !== null ? `; jij nu ${Math.round(avg)}.` : '.'}
          </p>
        )}
        {limit !== null && progress.timeFraction !== null && (
          <p>Loopt de tijdbalk vóór de afstandsbalk, dan zit je gemiddeld onder de {limit}.</p>
        )}
        {!progress.fromStart && <p>Gemeten vanaf {started}: het begin van deze sectie viel buiten beeld.</p>}
        {section.max_speed_note && <p>Maximum: {section.max_speed_note}</p>}
        {section.max_speed_depends_on_signs && <p>Bij drukte geldt het matrixbord; de trajectcontrole staat dan uit.</p>}
        <p className="text-[10px] text-slate-500">Trajecten: {section.source}</p>
      </div>
    </div>
  );
}
