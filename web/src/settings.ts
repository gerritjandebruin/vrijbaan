/** Instellingen, per toestel bewaard in localStorage. */

export interface Settings {
  useLocation: boolean;
  lookaheadKm: 10 | 20 | 30;
  /** 'none' voor echte GPS, anders een id uit SIMULATION_ROUTES. */
  simulationRoute: string;
  showPositionOnScreen: boolean;
  audioAlerts: boolean;
}

const KEY = 'vrijbaan_settings_v2';

export const DEFAULT_SETTINGS: Settings = {
  useLocation: true,
  lookaheadKm: 20,
  simulationRoute: 'none',
  showPositionOnScreen: false,
  audioAlerts: true,
};

export function loadSettings(): Settings {
  try {
    const saved = localStorage.getItem(KEY);
    if (saved) return { ...DEFAULT_SETTINGS, ...JSON.parse(saved) };
  } catch {
    // Geen opslag (privévenster): dan de standaard.
  }
  return DEFAULT_SETTINGS;
}

export function saveSettings(settings: Settings): void {
  try {
    localStorage.setItem(KEY, JSON.stringify(settings));
  } catch {
    // Niet erg; dan gelden de instellingen alleen deze sessie.
  }
}
