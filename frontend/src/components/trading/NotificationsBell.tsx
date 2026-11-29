import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { Bell } from 'lucide-react';
import { useMarkNotificationRead, useNotifications, useUnreadNotifications } from '@/hooks/useTrading';
import { formatTimeIst } from '@/utils/format';

/**
 * Unread count and latest notifications (created on the server from Kafka order events). Polled every 15 s
 * until real-time push arrives in Phase 8.
 */
export function NotificationsBell() {
  const [open, setOpen] = useState(false);
  const unread = useUnreadNotifications();
  const list = useNotifications(open);
  const markRead = useMarkNotificationRead();
  const ref = useRef<HTMLDivElement>(null);
  const count = unread.data?.unread ?? 0;

  useEffect(() => {
    if (!open) return;
    const close = (e: MouseEvent) => {
      if (!ref.current?.contains(e.target as Node)) setOpen(false);
    };
    document.addEventListener('mousedown', close);
    return () => document.removeEventListener('mousedown', close);
  }, [open]);

  return (
    <div ref={ref} className="relative">
      <button
        type="button"
        aria-label={count > 0 ? `Notifications, ${count} unread` : 'Notifications'}
        aria-expanded={open}
        onClick={() => setOpen((o) => !o)}
        className="relative rounded-sm p-1.5 text-fg-muted hover:bg-surface-3 hover:text-fg"
      >
        <Bell className="h-4 w-4" aria-hidden />
        {count > 0 && (
          <span className="absolute -right-0.5 -top-0.5 min-w-[16px] rounded-full bg-down px-1 text-center text-[10px] font-bold leading-4 text-white">
            {count > 99 ? '99+' : count}
          </span>
        )}
      </button>
      {open && (
        <div className="absolute right-0 z-30 mt-1 w-[min(360px,calc(100vw-24px))] rounded-sm border border-line bg-surface-3 shadow-lg">
          <div className="border-b border-line px-3 py-2 text-[11px] font-semibold uppercase tracking-wider text-fg-muted">
            Notifications
          </div>
          <ul className="max-h-[360px] overflow-y-auto">
            {list.isPending && <li className="px-3 py-3 text-fg-muted">Loading…</li>}
            {list.error && <li className="px-3 py-3 text-down">Could not load notifications.</li>}
            {list.data?.content.length === 0 && <li className="px-3 py-6 text-center text-fg-muted">No notifications yet.</li>}
            {list.data?.content.map((n) => (
              <li key={n.id} className={`border-b border-line/60 px-3 py-2 ${n.read ? 'opacity-60' : ''}`}>
                <div className="flex items-baseline justify-between gap-2">
                  <span className="font-semibold">{n.title}</span>
                  <span className="text-[11px] text-fg-muted">{formatTimeIst(n.createdAt)}</span>
                </div>
                <p className="text-fg-muted">{n.message}</p>
                <div className="mt-1 flex gap-3 text-[11px]">
                  {n.symbol && (
                    <Link to={`/trade/${encodeURIComponent(n.symbol)}`} onClick={() => setOpen(false)} className="text-accent hover:underline">
                      Open {n.symbol}
                    </Link>
                  )}
                  {!n.read && (
                    <button type="button" onClick={() => markRead.mutate(n.id)} className="text-fg-muted hover:text-fg">
                      Mark as read
                    </button>
                  )}
                </div>
              </li>
            ))}
          </ul>
        </div>
      )}
    </div>
  );
}
