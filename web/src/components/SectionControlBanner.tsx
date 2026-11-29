import { Gauge } from 'lucide-react';
import type { SectionControl } from '../api';
import { formatDistance } from '../format';
import { MatrixSign } from './MatrixSign';

/**
 * Trajectcontrole: zit je erin, dan hoe ver nog tot het eind; anders hoe ver tot het begin. Alleen de
 * eerste; aaneensluitende secties voegt de server al samen tot één traject.
 */
export function SectionControlBanner({ sections }: { sections?: SectionControl[] }) {
  const section = sections?.[0];
  if (!section) return null;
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
          {section.max_speed_conditional ? ` · ${section.max_speed_conditional}` : ''}
        </p>
        <p className="text-[10px] text-sky-400/60">Trajecten: {section.source}</p>
      </div>
      {section.max_speed_kmh !== null && (
        <MatrixSign sign={{ lane: null, symbol: 'speed', speed: section.max_speed_kmh }} size="md" />
      )}
    </div>
  );
}
