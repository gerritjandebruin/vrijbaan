import React from 'react';
import { WifiOff } from 'lucide-react';
import { BottomNav, type ActiveTab } from './components/BottomNav';
import { TopBar } from './components/TopBar';
import { FeedbackDialog } from './components/FeedbackDialog';
import { OnderwegView } from './views/OnderwegView';
import { OverzichtView } from './views/OverzichtView';
import { InstellingenView } from './views/InstellingenView';
import { usePosition } from './hooks/usePosition';
import { useAhead } from './hooks/useAhead';
import { useWakeLock } from './hooks/useWakeLock';
import { loadSettings, saveSettings, type Settings } from './settings';

export default function App() {
  const [tab, setTab] = React.useState<ActiveTab>('onderweg');
  const [feedbackOpen, setFeedbackOpen] = React.useState(false);
  const [settings, setSettings] = React.useState<Settings>(loadSettings);

  const changeSettings = React.useCallback((patch: Partial<Settings>) => {
    setSettings(previous => {
      const next = { ...previous, ...patch };
      saveSettings(next);
      return next;
    });
  }, []);

  const { fix, permission, requestLocation, simulation } = usePosition(settings.useLocation, settings.simulationRoute);
  const { ahead, error, busy, refresh } = useAhead(settings.useLocation ? fix : null, settings.lookaheadKm);

  // Het scherm blijft aan zolang Onderweg open is en locatie aan staat.
  useWakeLock(tab === 'onderweg' && settings.useLocation);

  const [online, setOnline] = React.useState(navigator.onLine);
  React.useEffect(() => {
    const on = () => setOnline(true);
    const off = () => setOnline(false);
    window.addEventListener('online', on);
    window.addEventListener('offline', off);
    return () => {
      window.removeEventListener('online', on);
      window.removeEventListener('offline', off);
    };
  }, []);

  return (
    <div className="min-h-screen flex flex-col bg-slate-950 text-slate-100 font-sans pb-16">
      {!online && (
        <div className="bg-amber-600 text-black py-1 px-4 text-xs font-bold text-center flex items-center justify-center gap-1.5 z-50">
          <WifiOff className="w-3.5 h-3.5" />
          <span>Geen internetverbinding: de laatste gegevens blijven staan</span>
        </div>
      )}

      <TopBar
        lastUpdated={ahead?.updated_at ? ahead.updated_at * 1000 : null}
        isRefreshing={busy}
        onRefresh={refresh}
        fetchFailed={error !== null}
        onFeedback={() => setFeedbackOpen(true)}
      />
      {feedbackOpen && (
        <FeedbackDialog
          fix={settings.useLocation ? fix : null}
          ahead={settings.useLocation ? ahead : null}
          onClose={() => setFeedbackOpen(false)}
        />
      )}

      <main className="flex-1 flex flex-col">
        {tab === 'onderweg' && (
          <OnderwegView
            ahead={ahead}
            settings={settings}
            onSettingsChange={changeSettings}
            permission={permission}
            onRequestLocation={requestLocation}
            simulation={simulation}
          />
        )}
        {tab === 'overzicht' && <OverzichtView />}
        {tab === 'instellingen' && <InstellingenView settings={settings} onSettingsChange={changeSettings} />}
      </main>

      <BottomNav activeTab={tab} onTabChange={setTab} />
    </div>
  );
}
