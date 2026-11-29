import { useState } from 'react';
import { Panel } from '@/components/ui/Panel';
import { Pager } from '@/components/ui/Pager';
import { EmptyState, ErrorState, SkeletonRows } from '@/components/ui/States';
import { TradesTable } from '@/components/trading/TradesTable';
import { useUserTrades } from '@/hooks/useTrading';

/** Every execution of the user's orders, newest first. */
export function TradesPage() {
  const [page, setPage] = useState(0);
  const [symbol, setSymbol] = useState('');
  const trades = useUserTrades({ symbol: symbol.trim().toUpperCase() || undefined, page, size: 25 });

  return (
    <div className="mx-auto max-w-6xl space-y-3">
      <h1 className="text-base font-semibold">Trade history</h1>
      <Panel
        title="Executions"
        actions={
          <input
            aria-label="Filter by symbol"
            placeholder="Symbol…"
            value={symbol}
            onChange={(e) => {
              setSymbol(e.target.value);
              setPage(0);
            }}
            className="h-6 w-28 rounded-sm border border-line bg-surface-2 px-2 text-[12px] outline-none focus:border-accent"
          />
        }
      >
        {trades.data === undefined ? (
          trades.error ? <ErrorState error={trades.error} onRetry={() => trades.refetch()} /> : <SkeletonRows rows={8} />
        ) : trades.data.content.length === 0 ? (
          <EmptyState title="No trades yet" hint="When one of your orders executes, each fill is listed here." />
        ) : (
          <>
            <TradesTable trades={trades.data.content} />
            <Pager page={page} totalPages={trades.data.totalPages} totalElements={trades.data.totalElements} onChange={setPage} />
          </>
        )}
      </Panel>
    </div>
  );
}
