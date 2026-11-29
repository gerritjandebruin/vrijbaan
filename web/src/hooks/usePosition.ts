/**
 * Waar ben je: echte GPS, of een gesimuleerde rit over de meetpunten van een echte weg.
 *
 * De simulatie haalt de route bij de server (/api/route) en rijdt die af met de ingestelde snelheid, zodat
 * de hele keten (GPS-koppeling, rijrichting, borden en snelheden) met live data te testen is vanaf je bureau.
 */

import { useCallback, useEffect, useRef, useState } from 'react';
import { fetchRoute, type Carriageway, type Fix, type RoutePoint } from '../api';

export interface SimulationRoute {
  id: string;
  label: string;
  road: string;
  carriageway: Carriageway;
  fromKm: number;
  toKm: number;
}

/** Rechterrijbaan = oplopende hectometrering. */
export const SIMULATION_ROUTES: SimulationRoute[] = [
  { id: 'a2_utrecht', label: 'A2 Amsterdam → Utrecht', road: 'A2', carriageway: 'R', fromKm: 30, toKm: 75 },
  { id: 'a12_denhaag', label: 'A12 Utrecht → Den Haag', road: 'A12', carriageway: 'L', fromKm: 60, toKm: 5 },
  { id: 'a4_amsterdam', label: 'A4 Leiden → Amsterdam', road: 'A4', carriageway: 'L', fromKm: 40, toKm: 2 },
  { id: 'a10_ring', label: 'A10 Ring Amsterdam', road: 'A10', carriageway: 'R', fromKm: 0, toKm: 32 },
];

export type PermissionState = 'prompt' | 'granted' | 'denied' | 'unsupported';

function bearing(a: RoutePoint, b: RoutePoint): number {
  const rad = Math.PI / 180;
  const dLon = (b.lon - a.lon) * rad;
  const y = Math.sin(dLon) * Math.cos(b.lat * rad);
  const x =
    Math.cos(a.lat * rad) * Math.sin(b.lat * rad) - Math.sin(a.lat * rad) * Math.cos(b.lat * rad) * Math.cos(dLon);
  return ((Math.atan2(y, x) / rad) + 360) % 360;
}

/** Positie op `travelledKm` langs de route, geïnterpoleerd tussen twee meetpunten. */
function pointAt(points: RoutePoint[], travelledKm: number): { fix: Fix; km: number } | null {
  if (points.length < 2) return null;
  let left = travelledKm;
  for (let i = 0; i < points.length - 1; i++) {
    const a = points[i];
    const b = points[i + 1];
    const length = Math.abs(b.km - a.km);
    if (left <= length || i === points.length - 2) {
      const t = length > 0 ? Math.min(left / length, 1) : 0;
      return {
        fix: { lat: a.lat + t * (b.lat - a.lat), lon: a.lon + t * (b.lon - a.lon), bearing: bearing(a, b) },
        km: a.km + t * (b.km - a.km),
      };
    }
    left -= length;
  }
  return null;
}

export function usePosition(useLocation: boolean, simulationId: string) {
  const [fix, setFix] = useState<Fix | null>(null);
  const [permission, setPermission] = useState<PermissionState>('prompt');

  // Simulatie
  const route = SIMULATION_ROUTES.find(r => r.id === simulationId) ?? null;
  const [points, setPoints] = useState<RoutePoint[]>([]);
  const [routeError, setRouteError] = useState<string | null>(null);
  const [playing, setPlaying] = useState(true);
  const [speedKmh, setSpeedKmh] = useState(100);
  const [travelledKm, setTravelledKm] = useState(0);
  const lastBearing = useRef<number | null>(null);

  const routeLengthKm = points.length > 1 ? Math.abs(points[points.length - 1].km - points[0].km) : 0;
  const simKm = route && points.length > 1 ? (pointAt(points, travelledKm)?.km ?? null) : null;

  useEffect(() => {
    if (typeof navigator === 'undefined' || !navigator.geolocation) {
      setPermission('unsupported');
      return;
    }
    navigator.permissions
      ?.query({ name: 'geolocation' as PermissionName })
      .then(status => {
        setPermission(status.state as PermissionState);
        status.onchange = () => setPermission(status.state as PermissionState);
      })
      .catch(() => {});
  }, []);

  // Route ophalen bij het kiezen van een simulatie. De server heeft de configuratietabel nodig; die kan
  // vlak na het starten nog laden, dus bij een lege route over een paar seconden opnieuw.
  useEffect(() => {
    if (!route || !useLocation) return;
    let cancelled = false;
    let timer: number | undefined;
    const load = () =>
      fetchRoute(route.road, route.carriageway, route.fromKm, route.toKm)
        .then(r => {
          if (cancelled) return;
          if (r.points.length < 2) {
            setRouteError('Route nog niet beschikbaar; de server laadt de meetpunten.');
            timer = window.setTimeout(load, 5000);
            return;
          }
          setRouteError(null);
          setPoints(r.points);
          setTravelledKm(0);
        })
        .catch(e => {
          if (cancelled) return;
          setRouteError(String(e.message ?? e));
          timer = window.setTimeout(load, 5000);
        });
    setPoints([]);
    load();
    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
  }, [route?.id, useLocation]);

  // Rijden: elke seconde een stukje verder, aan het eind opnieuw beginnen.
  useEffect(() => {
    if (!route || !useLocation || !playing || points.length < 2) return;
    const timer = window.setInterval(() => {
      setTravelledKm(km => {
        const next = km + speedKmh / 3600;
        return next > routeLengthKm ? 0 : next;
      });
    }, 1000);
    return () => window.clearInterval(timer);
  }, [route?.id, useLocation, playing, speedKmh, points, routeLengthKm]);

  useEffect(() => {
    if (!route || !useLocation) return;
    const here = pointAt(points, travelledKm);
    if (here) setFix(here.fix);
  }, [route?.id, useLocation, points, travelledKm]);

  // Echte GPS
  useEffect(() => {
    if (route || !useLocation || !navigator.geolocation) return;
    const id = navigator.geolocation.watchPosition(
      pos => {
        setPermission('granted');
        // Stilstaand levert GPS geen richting; dan de laatste bekende, net als de Android-app.
        const heading = Number.isFinite(pos.coords.heading) && (pos.coords.speed ?? 0) > 1 ? pos.coords.heading : null;
        if (heading !== null) lastBearing.current = heading;
        setFix({ lat: pos.coords.latitude, lon: pos.coords.longitude, bearing: heading ?? lastBearing.current });
      },
      err => {
        if (err.code === err.PERMISSION_DENIED) setPermission('denied');
      },
      { enableHighAccuracy: true, maximumAge: 2000, timeout: 15000 },
    );
    return () => navigator.geolocation.clearWatch(id);
  }, [route?.id, useLocation]);

  useEffect(() => {
    if (!useLocation) setFix(null);
  }, [useLocation]);

  const requestLocation = useCallback(() => {
    navigator.geolocation?.getCurrentPosition(
      () => setPermission('granted'),
      err => err.code === err.PERMISSION_DENIED && setPermission('denied'),
      { enableHighAccuracy: true },
    );
  }, []);

  return {
    fix,
    permission,
    requestLocation,
    simulation: route
      ? {
          route,
          error: routeError,
          km: simKm,
          travelledKm,
          lengthKm: routeLengthKm,
          playing,
          speedKmh,
          togglePlaying: () => setPlaying(p => !p),
          setSpeedKmh,
          seek: (km: number) => setTravelledKm(Math.max(0, Math.min(km, routeLengthKm))),
        }
      : null,
  };
}
