import type { ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { Panel } from '@/components/ui/Panel';
import { ErrorState, SkeletonRows } from '@/components/ui/States';
import { PnlText } from './OrderStatusBadge';
import { usePerformance } from '@/hooks/useTrading';
import { formatInr, formatPercent } from '@/utils/format';

/** The user's own trading statistics (private). */
export function PerformancePanel() {
  const perf = usePerformance();
  const p = perf.data;
  return (
    <Panel
      title="Trading performance"
      actions={<Link to="/leaderboard" className="text-[11px] text-accent hover:underline">Leaderboard</Link>}
    >
      {!p ? (
        perf.error ? <ErrorState error={perf.error} onRetry={() => perf.refetch()} /> : <SkeletonRows rows={4} />
      ) : (
        <dl className="grid grid-cols-2 gap-x-6 gap-y-1.5 text-[12px] md:grid-cols-4">
          <Item label="Total return">
            <PnlText value={p.returnAmount}>{`${formatInr(p.returnAmount)} (${formatPercent(p.returnPercent)})`}</PnlText>
          </Item>
          <Item label="Rank">{p.rank ? `#${p.rank} of ${p.rankedTraders}` : 'Not ranked yet'}</Item>
          <Item label="Starting capital">{formatInr(p.startingCapital)}</Item>
          <Item label="Turnover">{formatInr(p.turnover)}</Item>
          <Item label="Trades">{`${p.trades} (${p.buyTrades} buy / ${p.sellTrades} sell)`}</Item>
          <Item label="Orders">{`${p.ordersPlaced} placed · ${p.openOrders} open`}</Item>
          <Item label="Filled / cancelled / rejected">{`${p.ordersFilled} / ${p.ordersCancelled} / ${p.ordersRejected}`}</Item>
          <Item label="Fill rate">{formatPercent(p.fillRatePercent).replace('+', '')}</Item>
          <Item label="Resting-order fills">{formatPercent(p.makerSharePercent).replace('+', '')}</Item>
          <Item label="Instruments traded">{p.instrumentsTraded}</Item>
          <Item label="Best holding">{p.bestHolding ?? '—'}</Item>
          <Item label="Worst holding">{p.worstHolding ?? '—'}</Item>
        </dl>
      )}
    </Panel>
  );
}

function Item({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div>
      <dt className="text-[10px] uppercase tracking-wider text-fg-muted">{label}</dt>
      <dd className="num font-mono">{children}</dd>
    </div>
  );
}
