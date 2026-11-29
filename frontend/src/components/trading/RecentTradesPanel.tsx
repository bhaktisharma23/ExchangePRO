import { useRecentTrades } from '@/hooks/useTrading';
import { EmptyState, ErrorState, SkeletonRows } from '@/components/ui/States';
import { formatPrice, formatTimeIst, formatVolume } from '@/utils/format';

/** "Time and sales": the latest executions in this instrument (anonymous). Green = buyer-initiated. */
export function RecentTradesPanel({ symbol }: { symbol: string }) {
  const trades = useRecentTrades(symbol, 30);
  if (!trades.data) {
    return trades.error ? <ErrorState error={trades.error} onRetry={() => trades.refetch()} /> : <SkeletonRows rows={6} label="Loading trades" />;
  }
  if (trades.data.length === 0) {
    return <EmptyState title="No trades yet" hint="Executions in this instrument will appear here." />;
  }
  return (
    <div className="max-h-[260px] overflow-y-auto text-[12px]">
      <table className="w-full" aria-label={`Recent trades ${symbol}`}>
        <thead className="sticky top-0 bg-surface text-[10px] uppercase tracking-wider text-fg-muted">
          <tr>
            <th className="pb-1 text-left font-medium">Time</th>
            <th className="pb-1 text-right font-medium">Price</th>
            <th className="pb-1 text-right font-medium">Qty</th>
          </tr>
        </thead>
        <tbody>
          {trades.data.map((t) => (
            <tr key={t.tradeId}>
              <td className="num py-0.5 font-mono text-fg-muted">{formatTimeIst(t.executedAt).replace(' IST', '')}</td>
              <td className={`num py-0.5 text-right font-mono ${t.takerSide === 'BUY' ? 'text-up' : 'text-down'}`}>
                {formatPrice(t.price)}
              </td>
              <td className="num py-0.5 text-right font-mono">{formatVolume(t.quantity)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
