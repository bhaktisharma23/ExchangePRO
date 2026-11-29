import { create } from 'zustand';

/**
 * Per-browser display preferences (not account data, so they stay in localStorage).
 * Storage can be unavailable (private mode, blocked site data): every access is guarded and defaults apply.
 */
interface Preferences {
  /** Ask for confirmation before an order is sent. */
  confirmOrders: boolean;
  /** Default order type in the order form. */
  defaultOrderType: 'LIMIT' | 'MARKET';
}

interface PreferencesState extends Preferences {
  set: (changes: Partial<Preferences>) => void;
}

const STORAGE_KEY = 'exchangepro.preferences';
const DEFAULTS: Preferences = { confirmOrders: true, defaultOrderType: 'LIMIT' };

function load(): Preferences {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    return raw ? { ...DEFAULTS, ...(JSON.parse(raw) as Partial<Preferences>) } : DEFAULTS;
  } catch {
    return DEFAULTS;
  }
}

export const usePreferences = create<PreferencesState>()((set, get) => ({
  ...load(),
  set: (changes) => {
    set(changes);
    try {
      const { confirmOrders, defaultOrderType } = get();
      localStorage.setItem(STORAGE_KEY, JSON.stringify({ confirmOrders, defaultOrderType }));
    } catch {
      // not persisted; the in-memory value still applies for this session
    }
  },
}));
