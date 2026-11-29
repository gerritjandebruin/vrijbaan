/**
 * Vraagt de server bij elke nieuwe positie wat er vóór je ligt.
 *
 * Hooguit één aanvraag tegelijk en minstens 2 s ertussen: GPS levert vaker posities dan nodig, en een
 * antwoord is ~1 kB. Sta je stil, dan toch elke 15 s, zodat nieuwe borden en files doorkomen. De
 * `tracker` uit het vorige antwoord gaat mee terug; daaruit bepaalt de server de rijrichting.
 */

import { useEffect, useRef, useState } from 'react';
import { fetchAhead, type Ahead, type Fix, type Tracker } from '../api';

const MIN_INTERVAL_MS = 2000;
const IDLE_INTERVAL_MS = 15000;

export function useAhead(fix: Fix | null, lookaheadKm: number) {
  const [ahead, setAhead] = useState<Ahead | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [lastFetch, setLastFetch] = useState<number | null>(null);
  const [busy, setBusy] = useState(false);

  const tracker = useRef<Tracker | null>(null);
  const latest = useRef<Fix | null>(fix);
  const inFlight = useRef(false);
  const lastSent = useRef(0);
  const pending = useRef<number | undefined>(undefined);

  latest.current = fix;

  const send = useRef<() => void>(() => {});
  send.current = () => {
    const current = latest.current;
    if (!current || inFlight.current) return;
    const wait = lastSent.current + MIN_INTERVAL_MS - Date.now();
    if (wait > 0) {
      window.clearTimeout(pending.current);
      pending.current = window.setTimeout(() => send.current(), wait);
      return;
    }
    inFlight.current = true;
    lastSent.current = Date.now();
    setBusy(true);
    fetchAhead(current, tracker.current, lookaheadKm)
      .then(result => {
        tracker.current = result.tracker;
        setAhead(result);
        setError(null);
        setLastFetch(Date.now());
      })
      // Een mislukte aanvraag wist niets: in een tunnel blijft het vorige beeld staan.
      .catch(e => setError(String(e?.message ?? e)))
      .finally(() => {
        inFlight.current = false;
        setBusy(false);
      });
  };

  useEffect(() => {
    if (fix) send.current();
  }, [fix?.lat, fix?.lon, lookaheadKm]);

  useEffect(() => {
    const timer = window.setInterval(() => {
      if (document.visibilityState === 'visible' && Date.now() - lastSent.current >= IDLE_INTERVAL_MS) {
        send.current();
      }
    }, 1000);
    return () => window.clearInterval(timer);
  }, []);

  useEffect(() => {
    if (!fix) {
      setAhead(null);
      tracker.current = null;
    }
  }, [fix === null]);

  return { ahead, error, lastFetch, busy, refresh: () => { lastSent.current = 0; send.current(); } };
}
