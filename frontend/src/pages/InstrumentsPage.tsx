import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { Panel } from '@/components/ui/Panel';
import { Pager } from '@/components/ui/Pager';
import { EmptyState, ErrorState, SkeletonRows } from '@/components/ui/States';
import { PriceChange } from '@/components/market/PriceChange';
import { WatchStar } from '@/components/trading/WatchStar';
import { instrumentApi } from '@/services/instrumentApi';
import { useMarketOverview } from '@/hooks/useMarketData';
import { useMarketStore } from '@/stores/marketStore';
import { formatPrice } from '@/utils/format';

/** Instrument explorer: search by symbol or company, filter by sector, with live simulated prices. */
export function InstrumentsPage() {
  useMarketOverview();
  const quotes = useMarketStore((s) => s.quotes);
  const [text, setText] = useState('');
  const [query, setQuery] = useState('');
  const [sector, setSector] = useState('');
  const [page, setPage] = useState(0);

  useEffect(() => {
    const t = setTimeout(() => {
      setQuery(text.trim());
      setPage(0);
    }, 250);
    return () => clearTimeout(t);
  }, [text]);

  const sectors = useQuery({ queryKey: ['instrument', 'sectors'], queryFn: ({ signal }) => instrumentApi.sectors(signal), staleTime: 3_600_000 });
  const result = useQuery({
    queryKey: ['instrument', 'browse', query, sector, page],
    queryFn: ({ signal }) => instrumentApi.browse({ query, sector, page, size: 15 }, signal),
    placeholderData: keepPreviousData,
  });

  return (
    <div className="mx-auto max-w-6xl space-y-3">
      <div>
        <h1 className="text-base font-semibold">Instruments</h1>
        <p className="text-fg-muted">NSE-listed equities available for simulated trading. Prices are SIMULATED.</p>
      </div>
      <Panel
        title={result.data ? `${result.data.totalElements} instruments` : 'Instruments'}
        actions={
          <div className="flex gap-2">
            <input
              aria-label="Search instruments by symbol or company"
              placeholder="Search symbol or company…"
              value={text}
              onChange={(e) => setText(e.target.value)}
              className="h-6 w-52 rounded-sm border border-line bg-surface-2 px-2 text-[12px] outline-none focus:border-accent"
            />
            <select
              aria-label="Sector"
              value={sector}
              onChange={(e) => {
                setSector(e.target.value);
                setPage(0);
              }}
              className="h-6 rounded-sm border border-line bg-surface-2 px-1 text-[12px] outline-none focus:border-accent"
            >
              <option value="">All sectors</option>
              {sectors.data?.map((s) => <option key={s} value={s}>{s}</option>)}
            </select>
          </div>
        }
      >
        {result.data === undefined ? (
          result.error ? <ErrorState error={result.error} onRetry={() => result.refetch()} /> : <SkeletonRows rows={10} />
        ) : result.data.content.length === 0 ? (
          <EmptyState title="No instruments match" hint="Try another name, symbol or sector." />
        ) : (
          <>
            <div className="overflow-x-auto">
              <table className="w-full min-w-[640px] text-left">
                <thead className="text-[10px] uppercase tracking-wider text-fg-muted">
                  <tr className="border-b border-line">
                    <th className="w-6 py-1.5"><span className="sr-only">Watch</span></th>
                    <th className="py-1.5 pr-3 font-medium">Symbol</th>
                    <th className="py-1.5 pr-3 font-medium">Company</th>
                    <th className="py-1.5 pr-3 font-medium">Sector</th>
                    <th className="py-1.5 pr-3 text-right font-medium">LTP</th>
                    <th className="py-1.5 pr-3 text-right font-medium">Change</th>
                    <th className="py-1.5 font-medium"><span className="sr-only">Trade</span></th>
                  </tr>
                </thead>
                <tbody>
                  {result.data.content.map((i) => {
                    const q = quotes[i.symbol];
                    return (
                      <tr key={i.symbol} className="border-b border-line/60 hover:bg-surface-2">
                        <td className="py-1.5"><WatchStar symbol={i.symbol} /></td>
                        <td className="py-1.5 pr-3 font-semibold">{i.symbol}</td>
                        <td className="max-w-[260px] truncate py-1.5 pr-3 text-fg-muted">{i.name}</td>
                        <td className="py-1.5 pr-3 text-fg-muted">{i.sector}</td>
                        <td className="num py-1.5 pr-3 text-right font-mono">{q ? formatPrice(q.lastPrice) : '—'}</td>
                        <td className="py-1.5 pr-3 text-right">{q && <PriceChange change={q.change} changePercent={q.changePercent} />}</td>
                        <td className="py-1.5 text-right">
                          <Link to={`/trade/${encodeURIComponent(i.symbol)}`} className="rounded-sm border border-accent/40 px-2 py-0.5 text-[11px] font-semibold text-accent hover:bg-accent/10">
                            Trade
                          </Link>
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
            <Pager page={page} totalPages={result.data.totalPages} totalElements={result.data.totalElements} onChange={setPage} />
          </>
        )}
      </Panel>
    </div>
  );
}
