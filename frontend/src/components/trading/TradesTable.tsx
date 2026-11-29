import { Link } from 'react-router-dom';
import { SideLabel } from './OrderStatusBadge';
import { formatDateTimeIst, formatInr, formatPrice } from '@/utils/format';
import type { UserTrade } from '@/types/trading';

/** The user's own executions. MAKER = their order was resting in the book; TAKER = it was the incoming order. */
export function TradesTable({ trades }: { trades: UserTrade[] }) {
  return (
    <div className="overflow-x-auto">
      <table className="w-full min-w-[720px] text-left">
        <thead className="text-[10px] uppercase tracking-wider text-fg-muted">
          <tr className="border-b border-line">
            <th className="py-1.5 pr-3 font-medium">Executed</th>
            <th className="py-1.5 pr-3 font-medium">Symbol</th>
            <th className="py-1.5 pr-3 font-medium">Side</th>
            <th className="py-1.5 pr-3 text-right font-medium">Qty</th>
            <th className="py-1.5 pr-3 text-right font-medium">Price</th>
            <th className="py-1.5 pr-3 text-right font-medium">Value</th>
            <th className="py-1.5 font-medium">Liquidity</th>
          </tr>
        </thead>
        <tbody>
          {trades.map((t) => (
            <tr key={`${t.tradeId}-${t.side}`} className="border-b border-line/60 hover:bg-surface-2">
              <td className="py-1.5 pr-3 text-fg-muted">{formatDateTimeIst(t.executedAt)}</td>
              <td className="py-1.5 pr-3">
                <Link to={`/trade/${encodeURIComponent(t.symbol)}`} className="font-semibold hover:text-accent">{t.symbol}</Link>
              </td>
              <td className="py-1.5 pr-3"><SideLabel side={t.side} /></td>
              <td className="num py-1.5 pr-3 text-right font-mono">{t.quantity}</td>
              <td className="num py-1.5 pr-3 text-right font-mono">{formatPrice(t.price)}</td>
              <td className="num py-1.5 pr-3 text-right font-mono">{formatInr(t.value)}</td>
              <td className="py-1.5 text-[11px] text-fg-muted">{t.liquidity}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
