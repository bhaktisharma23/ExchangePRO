import { Link } from 'react-router-dom';
import { Panel } from '@/components/ui/Panel';
import { EmptyState, ErrorState, SkeletonRows } from '@/components/ui/States';
import { HoldingsTable } from '@/components/trading/HoldingsTable';
import { PerformancePanel } from '@/components/trading/PerformancePanel';
import { PnlText } from '@/components/trading/OrderStatusBadge';
import { usePortfolio } from '@/hooks/useTrading';
import { formatInr, formatTimeIst } from '@/utils/format';

/** Cash, holdings and profit/loss, valued at the latest SIMULATED price. */
export function PortfolioPage() {
  const portfolio = usePortfolio();
  const p = portfolio.data;

  return (
    <div className="mx-auto max-w-6xl space-y-3">
      <div className="flex flex-wrap items-end justify-between gap-2">
        <div>
          <h1 className="text-base font-semibold">Portfolio</h1>
          <p className="text-fg-muted">Virtual funds. Valued at {p ? p.priceSource.label : 'simulated'} prices{p?.pricesAsOf ? ` as of ${formatTimeIst(p.pricesAsOf)}` : ''}.</p>
        </div>
        {p && (
          <span className="rounded-sm border border-warn/40 bg-warn/10 px-1.5 py-0.5 text-[11px] font-bold tracking-wider text-warn">
            {p.priceSource.label}
          </span>
        )}
      </div>

      {!p ? (
        portfolio.error ? <ErrorState error={portfolio.error} onRetry={() => portfolio.refetch()} /> : <SkeletonRows rows={4} />
      ) : (
        <>
          <div className="grid grid-cols-2 gap-px overflow-hidden rounded-sm border border-line bg-line md:grid-cols-3 lg:grid-cols-6">
            <Stat label="Total equity" value={formatInr(p.totalEquity)} />
            <Stat label="Available cash" value={formatInr(p.availableCash)} />
            <Stat label="Reserved cash" value={formatInr(p.reservedCash)} />
            <Stat label="Invested" value={formatInr(p.investedCost)} />
            <Stat label="Unrealized P&L" value={formatInr(p.unrealizedPnl)} pnl={p.unrealizedPnl} />
            <Stat label="Realized P&L" value={formatInr(p.realizedPnl)} pnl={p.realizedPnl} />
          </div>
          <PerformancePanel />
          <Panel title={`Holdings (${p.holdings.length})`}>
            {p.holdings.length === 0 ? (
              <EmptyState
                title="You do not hold any shares yet"
                hint="Buy an instrument from the trading terminal; it will appear here with its average price and P&L."
                action={<Link to="/trade/RELIANCE" className="text-accent hover:underline">Open the trading terminal</Link>}
              />
            ) : (
              <HoldingsTable holdings={p.holdings} />
            )}
          </Panel>
        </>
      )}
    </div>
  );
}

function Stat({ label, value, pnl }: { label: string; value: string; pnl?: string }) {
  return (
    <div className="bg-surface px-3 py-2.5">
      <p className="text-[10px] uppercase tracking-wider text-fg-muted">{label}</p>
      {pnl !== undefined ? (
        <p className="text-base font-semibold"><PnlText value={pnl}>{value}</PnlText></p>
      ) : (
        <p className="num font-mono text-base font-semibold">{value}</p>
      )}
    </div>
  );
}
