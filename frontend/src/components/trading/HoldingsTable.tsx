import { Link } from 'react-router-dom';
import { PnlText } from './OrderStatusBadge';
import { formatInr, formatPercent, formatPrice } from '@/utils/format';
import type { Holding } from '@/types/trading';

/** Holdings valued at the latest SIMULATED price. */
export function HoldingsTable({ holdings, compact = false }: { holdings: Holding[]; compact?: boolean }) {
  return (
    <div className="overflow-x-auto">
      <table className={`w-full text-left ${compact ? 'min-w-[420px] text-[12px]' : 'min-w-[860px]'}`}>
        <thead className="text-[10px] uppercase tracking-wider text-fg-muted">
          <tr className="border-b border-line">
            <th className="py-1.5 pr-3 font-medium">Symbol</th>
            <th className="py-1.5 pr-3 text-right font-medium">Qty</th>
            {!compact && <th className="py-1.5 pr-3 text-right font-medium">Reserved</th>}
            <th className="py-1.5 pr-3 text-right font-medium">Avg price</th>
            <th className="py-1.5 pr-3 text-right font-medium">LTP</th>
            {!compact && <th className="py-1.5 pr-3 text-right font-medium">Invested</th>}
            {!compact && <th className="py-1.5 pr-3 text-right font-medium">Value</th>}
            <th className="py-1.5 pr-3 text-right font-medium">Unrealized P&amp;L</th>
            {!compact && <th className="py-1.5 text-right font-medium">Realized P&amp;L</th>}
          </tr>
        </thead>
        <tbody>
          {holdings.map((h) => (
            <tr key={h.symbol} className="border-b border-line/60 hover:bg-surface-2">
              <td className="py-1.5 pr-3">
                <Link to={`/trade/${encodeURIComponent(h.symbol)}`} className="font-semibold hover:text-accent">{h.symbol}</Link>
              </td>
              <td className="num py-1.5 pr-3 text-right font-mono">{h.quantity}</td>
              {!compact && <td className="num py-1.5 pr-3 text-right font-mono text-fg-muted">{h.reservedQuantity}</td>}
              <td className="num py-1.5 pr-3 text-right font-mono">{formatPrice(h.averagePrice)}</td>
              <td className="num py-1.5 pr-3 text-right font-mono">{formatPrice(h.lastPrice)}</td>
              {!compact && <td className="num py-1.5 pr-3 text-right font-mono">{formatInr(h.costBasis)}</td>}
              {!compact && <td className="num py-1.5 pr-3 text-right font-mono">{formatInr(h.marketValue)}</td>}
              <td className="py-1.5 pr-3 text-right">
                <PnlText value={h.unrealizedPnl}>
                  {`${formatInr(h.unrealizedPnl)}${h.unrealizedPnlPercent ? ` (${formatPercent(h.unrealizedPnlPercent)})` : ''}`}
                </PnlText>
              </td>
              {!compact && (
                <td className="py-1.5 text-right"><PnlText value={h.realizedPnl}>{formatInr(h.realizedPnl)}</PnlText></td>
              )}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
