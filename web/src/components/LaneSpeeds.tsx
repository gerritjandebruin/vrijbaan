import type { LaneSpeed } from '../api';
import { SPEED_BG, speedColor } from '../format';

/**
 * Snelheid per rijstrook naast elkaar, links de linkerstrook, zoals je de weg voor je ziet. Laat bij een
 * afritfile zien welke strook vaststaat terwijl het gemiddelde nog "langzaam" zegt.
 */
export function LaneSpeeds({ lanes, size = 'sm' }: { lanes?: LaneSpeed[]; size?: 'sm' | 'xs' }) {
  if (!lanes || lanes.length < 2) return null;
  const box = size === 'sm' ? 'min-w-9 h-7 text-xs' : 'min-w-7 h-5 text-[10px]';
  return (
    <div className="flex gap-1" aria-label="Snelheid per rijstrook">
      {lanes.map(lane => (
        <div
          key={lane.lane}
          className={`${box} px-1 rounded-md ${SPEED_BG[speedColor(lane.average_speed_kmh)]} text-black/80 font-mono font-bold flex items-center justify-center`}
          title={`Strook ${lane.lane}: ${Math.round(lane.average_speed_kmh)} km/u`}
        >
          {Math.round(lane.average_speed_kmh)}
        </div>
      ))}
    </div>
  );
}
