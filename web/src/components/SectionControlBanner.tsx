import { Gauge } from 'lucide-react';
import type { SectionControl } from '../api';
import { formatDistance } from '../format';

/**
 * Trajectcontrole: zit je erin, dan hoe ver nog tot het eind; anders hoe ver tot het begin. Alleen de
 * eerste; twee achter elkaar binnen de vooruitblik is zeldzaam.
 */
export function SectionControlBanner({ sections }: { sections?: SectionControl[] }) {
  const section = sections?.[0];
  if (!section) return null;
  return (
    <div className="w-full flex items-center gap-3 rounded-2xl border border-sky-800/60 bg-sky-950/50 px-4 py-3 text-sky-100">
      <Gauge className="w-5 h-5 text-sky-300 shrink-0" />
      <div className="min-w-0">
        <p className="text-sm font-bold">
          {section.is_here
            ? `Trajectcontrole, nog ${formatDistance(section.until_distance_km)}`
            : `Trajectcontrole over ${formatDistance(section.distance_km)}`}
        </p>
        <p className="text-xs text-sky-300/80 truncate">
          {section.name} · {formatDistance(section.length_km)} lang
        </p>
      </div>
    </div>
  );
}
