import { CheckCircle2, Info, X, XCircle } from 'lucide-react';
import { useToastStore, type ToastTone } from '@/stores/toastStore';

const toneStyle: Record<ToastTone, string> = {
  success: 'border-up/40 text-up',
  error: 'border-down/40 text-down',
  info: 'border-accent/40 text-accent',
};

const toneIcon: Record<ToastTone, typeof Info> = { success: CheckCircle2, error: XCircle, info: Info };

/** Bottom-right stack of toasts. Announced to screen readers (polite; errors assertive). */
export function Toaster() {
  const toasts = useToastStore((s) => s.toasts);
  const dismiss = useToastStore((s) => s.dismiss);
  return (
    <div className="pointer-events-none fixed bottom-3 right-3 z-50 flex w-[min(360px,calc(100vw-24px))] flex-col gap-2">
      {toasts.map((t) => {
        const Icon = toneIcon[t.tone];
        return (
          <div
            key={t.id}
            role={t.tone === 'error' ? 'alert' : 'status'}
            className={`pointer-events-auto flex items-start gap-2 rounded-sm border bg-surface-3 px-3 py-2 shadow-lg ${toneStyle[t.tone]}`}
          >
            <Icon className="mt-0.5 h-4 w-4 shrink-0" aria-hidden />
            <div className="min-w-0 flex-1">
              <p className="font-semibold">{t.title}</p>
              {t.message && <p className="mt-0.5 text-fg-muted">{t.message}</p>}
            </div>
            <button
              type="button"
              aria-label="Dismiss notification"
              onClick={() => dismiss(t.id)}
              className="text-fg-muted hover:text-fg"
            >
              <X className="h-3.5 w-3.5" aria-hidden />
            </button>
          </div>
        );
      })}
    </div>
  );
}
