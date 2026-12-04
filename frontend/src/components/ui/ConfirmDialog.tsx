import { useEffect, useId, useRef, type ReactNode } from 'react';
import { Button } from './Button';

interface ConfirmDialogProps {
  open: boolean;
  title: string;
  children: ReactNode;
  confirmLabel: string;
  cancelLabel?: string;
  tone?: 'default' | 'buy' | 'sell' | 'danger';
  busy?: boolean;
  /** The confirm button is shown but cannot be pressed (e.g. the order is not valid). */
  confirmDisabled?: boolean;
  /** 'lg' is wide enough for two columns of content side by side. */
  size?: 'md' | 'lg';
  onConfirm: () => void;
  onCancel: () => void;
}

const toneClass = {
  default: '',
  buy: '!bg-up hover:!bg-up/90',
  sell: '!bg-down hover:!bg-down/90',
  danger: '!bg-down hover:!bg-down/90',
};

/**
 * Modal confirmation built on the native <dialog> element: focus is trapped inside, Escape cancels, and the
 * page behind is inert. Used before placing and cancelling orders.
 */
export function ConfirmDialog({
  open,
  title,
  children,
  confirmLabel,
  cancelLabel = 'Cancel',
  tone = 'default',
  busy = false,
  confirmDisabled = false,
  size = 'md',
  onConfirm,
  onCancel,
}: ConfirmDialogProps) {
  const ref = useRef<HTMLDialogElement>(null);
  const titleId = useId();

  useEffect(() => {
    const dialog = ref.current;
    if (!dialog) return;
    if (open && !dialog.open) {
      // jsdom has no showModal; fall back to the open attribute there.
      if (typeof dialog.showModal === 'function') dialog.showModal();
      else dialog.setAttribute('open', '');
    } else if (!open && dialog.open) {
      if (typeof dialog.close === 'function') dialog.close();
      else dialog.removeAttribute('open');
    }
  }, [open]);

  if (!open) return null;
  return (
    <dialog
      ref={ref}
      aria-labelledby={titleId}
      onCancel={(e) => {
        e.preventDefault();
        if (!busy) onCancel();
      }}
      className={`m-auto max-h-[calc(100vh-32px)] ${
        size === 'lg' ? 'w-[min(720px,calc(100vw-32px))]' : 'w-[min(420px,calc(100vw-32px))]'
      } rounded-sm border border-line bg-surface-3 p-0 text-fg backdrop:bg-black/30`}
    >
      <div className="border-b border-line px-4 py-3">
        <h2 id={titleId} className="text-sm font-semibold">
          {title}
        </h2>
      </div>
      <div className="px-4 py-3 text-fg-muted">{children}</div>
      <div className="flex justify-end gap-2 border-t border-line px-4 py-3">
        <Button type="button" variant="secondary" onClick={onCancel} disabled={busy}>
          {cancelLabel}
        </Button>
        <Button
          type="button"
          onClick={onConfirm}
          loading={busy}
          disabled={confirmDisabled}
          className={toneClass[tone]}
          autoFocus={!confirmDisabled}
        >
          {confirmLabel}
        </Button>
      </div>
    </dialog>
  );
}
