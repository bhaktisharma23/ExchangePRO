import { Panel } from '@/components/ui/Panel';
import { EmptyState, ErrorState, SkeletonRows } from '@/components/ui/States';
import { PnlText } from '@/components/trading/OrderStatusBadge';
import { useLeaderboard } from '@/hooks/useTrading';
import { formatPercent, formatTimeIst } from '@/utils/format';

/**
 * Traders ranked by % return on their virtual capital. Only display names, ranks, returns and trade counts are
 * shown: other users' balances, holdings and orders stay private.
 */
export function LeaderboardPage() {
  const board = useLeaderboard();
  const data = board.data;

  return (
    <div className="mx-auto max-w-3xl space-y-3">
      <div className="flex flex-wrap items-end justify-between gap-2">
        <div>
          <h1 className="text-base font-semibold">Leaderboard</h1>
          <p className="text-fg-muted">
            Return on the virtual starting capital, valued at {data?.priceSource ?? 'SIMULATED DATA'} prices.
            Only traders with at least one trade are ranked.
          </p>
        </div>
        {data && <span className="text-[11px] text-fg-muted">Updated {formatTimeIst(data.asOf)}</span>}
      </div>

      {data?.you && (
        <div className="flex items-center justify-between rounded-sm border border-accent/40 bg-accent/10 px-3 py-2">
          <span>
            Your rank: <strong className="num font-mono">#{data.you.rank}</strong> of {data.rankedTraders}
          </span>
          <PnlText value={data.you.returnPercent}>{formatPercent(data.you.returnPercent)}</PnlText>
        </div>
      )}

      <Panel title={`Top ${data?.top.length ?? ''} traders`}>
        {!data ? (
          board.error ? <ErrorState error={board.error} onRetry={() => board.refetch()} /> : <SkeletonRows rows={10} />
        ) : data.top.length === 0 ? (
          <EmptyState title="Nobody has traded yet" hint="Place your first order to appear on the leaderboard." />
        ) : (
          <table className="w-full text-left">
            <thead className="text-[10px] uppercase tracking-wider text-fg-muted">
              <tr className="border-b border-line">
                <th className="w-14 py-1.5 font-medium">Rank</th>
                <th className="py-1.5 font-medium">Trader</th>
                <th className="py-1.5 text-right font-medium">Trades</th>
                <th className="py-1.5 text-right font-medium">Return</th>
              </tr>
            </thead>
            <tbody>
              {data.top.map((e) => (
                <tr key={e.rank} className={`border-b border-line/60 ${e.you ? 'bg-accent/10' : ''}`} aria-current={e.you ? 'true' : undefined}>
                  <td className="num py-1.5 font-mono text-fg-muted">#{e.rank}</td>
                  <td className="py-1.5">
                    {e.displayName}
                    {e.you && <span className="ml-2 rounded-sm border border-accent/40 px-1 text-[10px] font-bold text-accent">YOU</span>}
                  </td>
                  <td className="num py-1.5 text-right font-mono">{e.trades}</td>
                  <td className="py-1.5 text-right"><PnlText value={e.returnPercent}>{formatPercent(e.returnPercent)}</PnlText></td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </Panel>
    </div>
  );
}
