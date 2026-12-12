/**
 * Client voor de Vrijbaan-server (server/ in deze repo). De typen volgen de JSON van de server één-op-één;
 * zie server/README.md voor de betekenis van de velden.
 */

export type Carriageway = 'R' | 'L' | '?';

export type Aspect =
  | 'red_cross'
  | 'merge_left'
  | 'merge_right'
  | 'closed_ahead'
  | 'speed_limit'
  | 'lane_open'
  | 'end_of_restrictions'
  | 'blank'
  | 'unknown';

export interface Place {
  label: string;
  name: string;
  kind: 'JUNCTION' | 'EXIT' | 'CROSSING' | 'STRUCTURE';
  km: number;
}

export interface Lane {
  lane: number | null;
  aspect: Aspect;
  speed_limit_kmh: number | null;
}

export interface GantryItem {
  type: 'gantry';
  distance_km: number;
  until_distance_km: number;
  km: number;
  gantry_count: number;
  has_closure: boolean;
  speed_limit_kmh: number | null;
  lanes: Lane[];
  /** Waarom een strook dicht is, bijv. "werkzaamheden"; null als NDW niets meldt. */
  cause_label?: string | null;
}

/** Gemiddelde snelheid op één rijstrook; strook 1 is de linkerstrook. */
export interface LaneSpeed {
  lane: number;
  average_speed_kmh: number;
}

export interface SlowItem {
  type: 'slow';
  distance_km: number;
  until_distance_km: number;
  km: number;
  level: 'slow' | 'jam';
  is_here: boolean;
  average_speed_kmh: number;
  min_speed_kmh: number;
  /** Per rijstrook over het wegvak; leeg als minder dan twee stroken bekend zijn. */
  lanes?: LaneSpeed[];
  /** Waarom het vaststaat, bijv. "ongeval"; null als NDW niets meldt. */
  cause_label?: string | null;
  /** Extra reistijd vanaf je positie ten opzichte van de maximumsnelheid. */
  delay_minutes?: number;
}

/** Spookrijder, ongeval, pechgeval, stilstaand voertuig of voorwerp vóór je dat geen file verklaart. */
export interface IncidentItem {
  type: 'incident';
  distance_km: number;
  until_distance_km: number;
  km: number;
  kind: 'wrong_way' | 'accident' | 'breakdown' | 'vehicle' | 'obstruction' | 'roadworks';
  label: string;
}

/** Een beweegbare brug op jouw weg die nu open is of binnen een half uur opengaat. */
export interface BridgeItem {
  type: 'bridge';
  distance_km: number;
  until_distance_km: number;
  km: number;
  is_open: boolean;
  /** Epoch-seconden. */
  opens_at: number;
  closes_at: number;
  near: Place | null;
}

/** Een afsluiting uit de planning van Rijkswaterstaat die nu geldt of binnen drie uur begint. */
export interface PlannedItem {
  type: 'planned';
  distance_km: number;
  until_distance_km: number;
  km: number;
  start: number | null;
  end: number | null;
  active: boolean;
  /** "rijbaan dicht" of "weg dicht". */
  label: string;
}

export type AheadItem = GantryItem | SlowItem;
export type TimelineItem = AheadItem | IncidentItem | BridgeItem | PlannedItem;

/** Een trajectcontrole op jouw weg en rijbaan. */
export interface SectionControl {
  name: string;
  road: string | null;
  distance_km: number;
  until_distance_km: number;
  length_km: number;
  section_count: number;
  is_here: boolean;
  /** Wat nu geldt, met de tijdregels uit OpenStreetMap toegepast. */
  max_speed_kmh: number | null;
  max_speed_base_kmh?: number | null;
  /** Bijv. "130 19:00-06:00, anders 100". */
  max_speed_note?: string | null;
  max_speed_depends_on_signs?: boolean;
  max_speed_conditional: string | null;
  /** Afwijkende snelheden op matrixborden in het traject; dan staat de trajectcontrole uit (OM). */
  matrix_speeds_kmh?: number[];
  osm_id: number;
  /** De huidige sectie: het OM middelt per sectie, niet over het hele traject. */
  section_osm_id?: number;
  section_until_km?: number | null;
  section_length_km?: number | null;
  source: string;
}

/** Toestand voor de rijrichting; de client stuurt hem bij elke aanvraag terug. */
export interface Tracker {
  road: string | null;
  anchor_km: number;
  direction: Carriageway;
}

export interface OnRoad {
  status: 'on_road';
  updated_at: number | null;
  tracker: Tracker;
  position: { road: string; carriageway: Carriageway; km: number; distance_to_road_m: number };
  place: { towards: string | null; label: string | null; previous: Place | null; next: Place | null };
  direction_known: boolean;
  speed_here_kmh: number | null;
  lane_speeds_here?: LaneSpeed[];
  sign_here_kmh: number | null;
  lookahead_km: number;
  profile: { from_km: number; to_km: number; average_speed_kmh: number | null }[];
  items: AheadItem[];
  section_controls?: SectionControl[];
  /** Los van items, zodat een client die ze niet kent het antwoord gewoon leest. */
  incidents?: IncidentItem[];
  bridges?: BridgeItem[];
  planned?: PlannedItem[];
  /** Extra reistijd over alle files en langzame stukken binnen lookahead. */
  delay_minutes?: number;
  /** De maximumsnelheid op het verkeersbord hier (wegkenmerken RWS), met het tijdvak al toegepast. */
  legal_speed_kmh?: number | null;
  /** Bijv. "6-19 u 100, anders 130". */
  legal_speed_note?: string | null;
}

export type Ahead =
  | OnRoad
  | {
      status: 'off_road' | 'awaiting_data';
      updated_at: number | null;
      /** Bij off_road de tracker die je meestuurde, zodat een kort gat de rijrichting niet wist. */
      tracker: Tracker | null;
      /** Ook naast de snelweg (N-weg zonder meetlussen) kun je in een trajectcontrole rijden. */
      section_controls?: SectionControl[];
    };

export interface Closure {
  sign_id: string;
  road: string | null;
  carriageway: Carriageway;
  km: number | null;
  lane: number | null;
  aspect: Aspect;
  hard: boolean;
  towards: string | null;
  near: Place | null;
}

export interface Jam {
  road: string;
  carriageway: Carriageway;
  km_from: number;
  km_to: number;
  length_km: number;
  average_speed_kmh: number;
  min_speed_kmh: number;
  towards: string | null;
  label: string | null;
  closures: Closure[];
}

/** Een rijksweg die nu dicht is of binnen een etmaal dichtgaat (planning Rijkswaterstaat). */
export interface PlannedClosure {
  road: string;
  carriageway: Carriageway;
  km_from: number;
  km_to: number;
  start: number | null;
  end: number | null;
  active: boolean;
  kind: string;
  label: string;
  towards: string | null;
  between: string | null;
}

export interface Overview {
  updated_at: number | null;
  jams: Jam[];
  closures: Closure[];
  planned?: PlannedClosure[];
}

export interface Health {
  ready: boolean;
  updated_at: number | null;
  signals_age_seconds: number | null;
  speeds_age_seconds: number | null;
  location_table_size: number;
  signals: number;
  measurements: number;
  last_error: string | null;
}

export interface RoutePoint {
  km: number;
  lat: number;
  lon: number;
}

/** Bytes die deze sessie over de lijn gingen, voor de 4G-rekening. */
let bytesThisSession = 0;
export const sessionBytes = () => bytesThisSession;

async function get<T>(path: string, params: Record<string, string | number | null | undefined> = {}): Promise<T> {
  const query = new URLSearchParams();
  for (const [key, value] of Object.entries(params)) {
    if (value !== null && value !== undefined) query.set(key, String(value));
  }
  const response = await fetch(`${path}?${query}`);
  if (!response.ok) throw new Error(`Server gaf HTTP ${response.status}`);
  const text = await response.text();
  bytesThisSession += Number(response.headers.get('content-length')) || text.length;
  return JSON.parse(text) as T;
}

export type FeedbackCategory = 'sign' | 'jam' | 'position' | 'alert' | 'other';

export interface FeedbackRequest {
  client: 'web';
  text: string;
  category: FeedbackCategory | null;
  lat?: number;
  lon?: number;
  bearing?: number | null;
  /** Het laatste antwoord van /api/ahead dat de app toonde. */
  ahead?: Ahead | null;
}

/** Stuurt een melding; geeft het id dat de server eraan gaf. */
export async function sendFeedback(request: FeedbackRequest): Promise<string> {
  const response = await fetch('/api/feedback', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
  if (response.status !== 201) throw new Error(`Server gaf HTTP ${response.status}`);
  return ((await response.json()) as { id: string }).id;
}

export interface Fix {
  lat: number;
  lon: number;
  bearing: number | null;
}

export function fetchAhead(fix: Fix, tracker: Tracker | null, lookaheadKm: number): Promise<Ahead> {
  return get<Ahead>('/api/ahead', {
    lat: fix.lat.toFixed(6),
    lon: fix.lon.toFixed(6),
    bearing: fix.bearing === null ? null : ((fix.bearing % 360) + 360) % 360,
    lookahead: lookaheadKm,
    road: tracker?.road,
    anchor_km: tracker?.road ? tracker.anchor_km : null,
    direction: tracker?.direction,
  });
}

export const fetchOverview = (road?: string) => get<Overview>('/api/overview', { road: road || null });
export const fetchHealth = () => get<Health>('/api/health');

export const fetchRoute = (road: string, carriageway: Carriageway, fromKm: number, toKm: number) =>
  get<{ points: RoutePoint[] }>('/api/route', { road, carriageway, from_km: fromKm, to_km: toKm });
