import { Link } from 'react-router-dom';
import { Panel } from '@/components/ui/Panel';
import { EmptyState, ErrorState, SkeletonRows } from '@/components/ui/States';
import { DataSourceBadge } from '@/components/market/DataSourceBadge';
import { QuoteTable } from '@/components/market/QuoteTable';
import { useMarketOverview } from '@/hooks/useMarketData';
import { useWatchlist } from '@/hooks/useTrading';
import { useMarketStore } from '@/stores/marketStore';

/** Full-page watchlist with live simulated quotes. */
export function WatchlistPage() {
  useMarketOverview();
  const watchlist = useWatchlist();
  const quotes = useMarketStore((s) => s.quotes);
  const rows = (watchlist.data ?? []).map((i) => quotes[i.symbol]).filter((q) => q !== undefined);

  return (
    <div className="mx-auto max-w-6xl space-y-3">
      <div className="flex flex-wrap items-end justify-between gap-2">
        <div>
          <h1 className="text-base font-semibold">Watchlist</h1>
          <p className="text-fg-muted">Saved to your account, so it follows you across devices.</p>
        </div>
        <DataSourceBadge />
      </div>
      <Panel title={`Watching ${watchlist.data?.length ?? 0}`}>
        {watchlist.data === undefined ? (
          watchlist.error ? <ErrorState error={watchlist.error} onRetry={() => watchlist.refetch()} /> : <SkeletonRows rows={6} />
        ) : watchlist.data.length === 0 ? (
          <EmptyState
            title="Your watchlist is empty"
            hint="Add instruments with the ☆ in the explorer or the trading terminal."
            action={<Link to="/instruments" className="text-accent hover:underline">Browse instruments</Link>}
          />
        ) : rows.length === 0 ? (
          <SkeletonRows rows={watchlist.data.length} label="Loading prices" />
        ) : (
          <QuoteTable quotes={rows} showWatch />
        )}
      </Panel>
    </div>
  );
}
