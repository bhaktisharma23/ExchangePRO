import { NavLink } from 'react-router-dom';
import { X } from 'lucide-react';
import { useToggleWatchlist, useWatchlist } from '@/hooks/useTrading';
import { useMarketStore } from '@/stores/marketStore';
import { EmptyState, ErrorState, SkeletonRows } from '@/components/ui/States';
import { formatPercent, formatPrice } from '@/utils/format';
import { direction } from '@/utils/market';

/** The user's watchlist with live (simulated) prices. Each row opens the instrument in the trading terminal. */
export function WatchlistPanel() {
  const watchlist = useWatchlist();
  const toggle = useToggleWatchlist();
  const quotes = useMarketStore((s) => s.quotes);

  if (!watchlist.data) {
    return watchlist.error
      ? <ErrorState error={watchlist.error} onRetry={() => watchlist.refetch()} />
      : <SkeletonRows rows={5} label="Loading watchlist" />;
  }
  if (watchlist.data.length === 0) {
    return <EmptyState title="Your watchlist is empty" hint="Use the ☆ next to any instrument to add it here." />;
  }
  return (
    <ul className="-mx-3 text-[12px]">
      {watchlist.data.map(({ symbol }) => {
        const q = quotes[symbol];
        const dir = direction(q?.change);
        return (
          <li key={symbol} className="group flex items-center">
            <NavLink
              to={`/trade/${encodeURIComponent(symbol)}`}
              className={({ isActive }) =>
                `flex flex-1 items-center justify-between gap-2 px-3 py-1.5 hover:bg-surface-2 ${isActive ? 'bg-surface-3' : ''}`
              }
            >
              <span className="font-semibold">{symbol}</span>
              <span className="text-right">
                <span className="num block font-mono">{q ? formatPrice(q.lastPrice) : '—'}</span>
                <span className={`num block font-mono text-[11px] ${dir > 0 ? 'text-up' : dir < 0 ? 'text-down' : 'text-fg-muted'}`}>
                  {q ? formatPercent(q.changePercent) : ''}
                </span>
              </span>
            </NavLink>
            <button
              type="button"
              aria-label={`Remove ${symbol} from watchlist`}
              onClick={() => toggle.mutate({ symbol, watched: true })}
              className="px-2 text-fg-muted opacity-60 hover:text-down group-hover:opacity-100"
            >
              <X className="h-3.5 w-3.5" aria-hidden />
            </button>
          </li>
        );
      })}
    </ul>
  );
}
