import { useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { Panel } from '@/components/ui/Panel';
import { Pager } from '@/components/ui/Pager';
import { Segmented } from '@/components/ui/Segmented';
import { EmptyState, ErrorState, SkeletonRows } from '@/components/ui/States';
import { OrdersTable } from '@/components/trading/OrdersTable';
import { useOrders } from '@/hooks/useTrading';
import { CLOSED_STATUSES, OPEN_STATUSES } from '@/types/trading';

type Tab = 'open' | 'history';

/** Open orders (cancellable) and completed orders (filled, cancelled, rejected). */
export function OrdersPage() {
  const [params, setParams] = useSearchParams();
  const tab: Tab = params.get('tab') === 'history' ? 'history' : 'open';
  const [page, setPage] = useState(0);
  const [symbol, setSymbol] = useState('');
  const orders = useOrders({
    status: tab === 'open' ? OPEN_STATUSES : CLOSED_STATUSES,
    symbol: symbol.trim() || undefined,
    page,
    size: 20,
  });

  return (
    <div className="mx-auto max-w-7xl space-y-3">
      <h1 className="text-base font-semibold">Orders</h1>
      <Panel
        title={tab === 'open' ? 'Open orders' : 'Completed orders'}
        actions={
          <div className="flex items-center gap-2">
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
            <Segmented
              label="Orders view"
              value={tab}
              onChange={(t) => {
                setParams(t === 'history' ? { tab: 'history' } : {});
                setPage(0);
              }}
              options={[
                { value: 'open', label: 'Open' },
                { value: 'history', label: 'Completed' },
              ]}
            />
          </div>
        }
      >
        {orders.data === undefined ? (
          orders.error ? <ErrorState error={orders.error} onRetry={() => orders.refetch()} /> : <SkeletonRows rows={8} />
        ) : orders.data.content.length === 0 ? (
          <EmptyState
            title={tab === 'open' ? 'No open orders' : 'No completed orders yet'}
            hint={tab === 'open' ? 'Limit orders that are not filled immediately wait here until filled or cancelled.' : 'Filled, cancelled and rejected orders appear here.'}
          />
        ) : (
          <>
            <OrdersTable orders={orders.data.content} cancellable={tab === 'open'} />
            <Pager page={page} totalPages={orders.data.totalPages} totalElements={orders.data.totalElements} onChange={setPage} />
          </>
        )}
      </Panel>
    </div>
  );
}
