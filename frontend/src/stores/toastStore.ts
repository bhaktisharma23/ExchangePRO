import { create } from 'zustand';

export type ToastTone = 'success' | 'error' | 'info';

export interface Toast {
  id: number;
  tone: ToastTone;
  title: string;
  message?: string;
}

interface ToastState {
  toasts: Toast[];
  show: (toast: Omit<Toast, 'id'>, durationMs?: number) => number;
  dismiss: (id: number) => void;
}

let nextId = 1;
const MAX_VISIBLE = 4;

/** Short-lived feedback messages ("Order placed", "Order rejected: ..."). Rendered by <Toaster/>. */
export const useToastStore = create<ToastState>()((set, get) => ({
  toasts: [],
  show: (toast, durationMs = 5000) => {
    const id = nextId++;
    set({ toasts: [...get().toasts, { ...toast, id }].slice(-MAX_VISIBLE) });
    if (durationMs > 0) {
      setTimeout(() => get().dismiss(id), durationMs);
    }
    return id;
  },
  dismiss: (id) => set({ toasts: get().toasts.filter((t) => t.id !== id) }),
}));

/** Convenience for non-component code. */
export const toast = {
  success: (title: string, message?: string) => useToastStore.getState().show({ tone: 'success', title, message }),
  error: (title: string, message?: string) => useToastStore.getState().show({ tone: 'error', title, message }, 8000),
  info: (title: string, message?: string) => useToastStore.getState().show({ tone: 'info', title, message }),
};
