import { CheckCircle2, Info, Sparkles, XCircle } from 'lucide-react';
import { useDebounced, useTradeInsight } from '@/hooks/useAssistant';
import { ErrorState, SkeletonRows } from '@/components/ui/States';
import { formatInr } from '@/utils/format';
import type { InsightPoint, TradeInsightQuery } from '@/types/assistant';

interface TradeInsightPanelProps {
  /** The intended order; null while the ticket is not valid yet. */
  query: TradeInsightQuery | null;
}

/**
 * The assistant's pros and cons for an order, side by side (stacked on narrow screens). Every point comes from
 * the server's rules over SIMULATED price history and the user's own account; this component only displays them.
 */
export function TradeInsightPanel({ query }: TradeInsightPanelProps) {
  const debounced = useDebounced(query, 400);
  const insight = useTradeInsight(debounced);
  const data = insight.data;

  return (
    <section aria-label="AI assistant: pros and cons" className="space-y-2 text-left">
      <header className="flex flex-wrap items-center gap-2">
        <Sparkles className="h-4 w-4 text-accent" aria-hidden />
        <h3 className="text-[13px] font-semibold text-fg">AI Assistant: pros &amp; cons</h3>
        <span className="rounded-sm border border-warn/40 bg-warn/10 px-1.5 py-px text-[10px] font-bold tracking-wider text-warn">
          SIMULATED DATA
        </span>
      </header>

      {query === null ? (
        <p className="text-[12px] text-fg-muted">Enter a valid quantity and price to see the pros and cons of this order.</p>
      ) : insight.isError && !data ? (
        <ErrorState error={insight.error} onRetry={() => void insight.refetch()} />
      ) : !data ? (
        <SkeletonRows rows={4} label="Analysing the order" />
      ) : (
        <>
          <p className="text-[12px] text-fg-muted">
            {data.side === 'BUY' ? 'Buying' : 'Selling'} {data.quantity} {data.symbol} at about{' '}
            <span className="num font-mono text-fg">{formatInr(data.price)}</span> per share, total{' '}
            <span className="num font-mono text-fg">{formatInr(data.orderValue)}</span>.
          </p>
          <div className={`grid gap-2 sm:grid-cols-2 ${insight.isFetching ? 'opacity-70' : ''}`}>
            <Column tone="pro" title="Pros" points={data.pros} />
            <Column tone="con" title="Cons" points={data.cons} />
          </div>
          <p className="text-[11px] text-fg-muted">{data.basis}</p>
        </>
      )}

      <p role="note" className="flex gap-1.5 rounded-sm border border-warn/40 bg-warn/10 px-2 py-1.5 text-[11px] text-fg">
        <Info className="mt-px h-3.5 w-3.5 shrink-0 text-warn" aria-hidden />
        <span>
          {data?.disclaimer ??
            'This assistant is not 100% accurate and is not financial advice. Past performance does not guarantee future results.'}
        </span>
      </p>
    </section>
  );
}

function Column({ tone, title, points }: { tone: 'pro' | 'con'; title: string; points: InsightPoint[] }) {
  const pro = tone === 'pro';
  const Icon = pro ? CheckCircle2 : XCircle;
  return (
    <div className={`rounded-sm border p-2 ${pro ? 'border-up/40 bg-up/5' : 'border-down/40 bg-down/5'}`}>
      <h4 className={`mb-1.5 text-[12px] font-semibold ${pro ? 'text-up' : 'text-down'}`}>
        {title} ({points.length})
      </h4>
      {points.length === 0 ? (
        <p className="text-[12px] text-fg-muted">Nothing notable found.</p>
      ) : (
        <ul className="space-y-1.5" aria-label={title}>
          {points.map((p) => (
            <li key={p.code} className="flex gap-1.5">
              <Icon className={`mt-0.5 h-3.5 w-3.5 shrink-0 ${pro ? 'text-up' : 'text-down'}`} aria-hidden />
              <div>
                <p className="text-[12px] font-medium text-fg">{p.title}</p>
                <p className="text-[11px] leading-snug text-fg-muted">{p.detail}</p>
              </div>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
