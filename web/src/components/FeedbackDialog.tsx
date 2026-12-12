import React from 'react';
import { Loader2, X } from 'lucide-react';
import { sendFeedback, type Ahead, type FeedbackCategory, type Fix } from '../api';

const CATEGORIES: { code: FeedbackCategory; label: string }[] = [
  { code: 'sign', label: 'Bord' },
  { code: 'jam', label: 'File' },
  { code: 'position', label: 'Positie' },
  { code: 'alert', label: 'Waarschuwing' },
  { code: 'other', label: 'Anders' },
];

interface Props {
  fix: Fix | null;
  ahead: Ahead | null;
  onClose: () => void;
}

/** Een korte melding: een snelle keuze en/of een tekst. Positie en het laatste antwoord gaan vanzelf mee. */
export function FeedbackDialog({ fix, ahead, onClose }: Props) {
  const [text, setText] = React.useState('');
  const [category, setCategory] = React.useState<FeedbackCategory | null>(null);
  const [state, setState] = React.useState<'idle' | 'sending' | 'sent'>('idle');
  const [error, setError] = React.useState<string | null>(null);

  const send = async () => {
    setState('sending');
    setError(null);
    try {
      await sendFeedback({
        client: 'web',
        text: text.trim(),
        category,
        ...(fix ? { lat: fix.lat, lon: fix.lon, bearing: fix.bearing } : {}),
        ahead,
      });
      setState('sent');
      window.setTimeout(onClose, 1200);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
      setState('idle');
    }
  };

  return (
    <div className="fixed inset-0 z-50 bg-black/70 flex items-end sm:items-center justify-center p-3" onClick={onClose}>
      <div
        role="dialog"
        aria-label="Feedback"
        className="w-full max-w-md bg-slate-900 border border-slate-800 rounded-2xl p-4 shadow-xl"
        onClick={e => e.stopPropagation()}
      >
        <div className="flex items-center justify-between mb-2">
          <h2 className="text-base font-bold text-white">Feedback</h2>
          <button onClick={onClose} aria-label="Sluiten" className="p-1 text-slate-400 hover:text-white">
            <X className="w-4 h-4" />
          </button>
        </div>
        {state === 'sent' ? (
          <p className="py-6 text-center text-emerald-300 font-semibold">Bedankt, verstuurd</p>
        ) : (
          <>
            <p className="text-xs text-slate-400 mb-3">
              Wat klopte er niet? Je laatste positie en wat de app toonde gaan mee, zodat het na te lopen is.
            </p>
            <div className="flex flex-wrap gap-2 mb-3">
              {CATEGORIES.map(c => (
                <button
                  key={c.code}
                  onClick={() => setCategory(category === c.code ? null : c.code)}
                  className={`px-3 py-1 rounded-full text-xs font-semibold border transition ${
                    category === c.code
                      ? 'bg-blue-600 border-blue-500 text-white'
                      : 'bg-slate-950 border-slate-700 text-slate-300 hover:border-slate-500'
                  }`}
                >
                  {c.label}
                </button>
              ))}
            </div>
            <textarea
              value={text}
              onChange={e => setText(e.target.value.slice(0, 1000))}
              rows={3}
              placeholder="Bijvoorbeeld: bord toonde 50, er stond niets"
              className="w-full rounded-xl bg-slate-950 border border-slate-700 p-2.5 text-sm text-slate-100 placeholder-slate-500 focus:outline-none focus:ring-2 focus:ring-blue-500"
            />
            {error && <p className="text-xs text-rose-400 mt-2">Versturen lukte niet: {error}</p>}
            <div className="flex justify-end gap-2 mt-3">
              <button onClick={onClose} className="px-4 py-2 rounded-xl text-sm text-slate-300 hover:text-white">
                Annuleren
              </button>
              <button
                onClick={send}
                disabled={state === 'sending' || (!text.trim() && category === null)}
                className="px-4 py-2 rounded-xl bg-blue-600 hover:bg-blue-500 text-white text-sm font-semibold disabled:opacity-40 flex items-center gap-1.5"
              >
                {state === 'sending' && <Loader2 className="w-4 h-4 animate-spin" />}
                Versturen
              </button>
            </div>
          </>
        )}
      </div>
    </div>
  );
}
