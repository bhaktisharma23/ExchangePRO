import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { Panel } from '@/components/ui/Panel';
import { Segmented } from '@/components/ui/Segmented';
import { EmptyState, ErrorState } from '@/components/ui/States';
import { DataSourceBadge } from '@/components/market/DataSourceBadge';
import { PriceChange } from '@/components/market/PriceChange';
import { CandlestickChart } from '@/charts/CandlestickChart';
import { OrderForm } from '@/components/trading/OrderForm';
import { OrderBookPanel } from '@/components/trading/OrderBookPanel';
import { RecentTradesPanel } from '@/components/trading/RecentTradesPanel';
import { OrdersTable } from '@/components/trading/OrdersTable';
import { HoldingsTable } from '@/components/trading/HoldingsTable';
import { WatchlistPanel } from '@/components/trading/WatchlistPanel';
import { WatchStar } from '@/components/trading/WatchStar';
import { useCandles, useInstrument, useLiveQuote, useMarketOverview } from '@/hooks/useMarketData';
import { useOrderBook, useOrders, usePortfolio } from '@/hooks/useTrading';
import { useMyAccount } from '@/hooks/useAccount';
import { useAuthStore } from '@/stores/authStore';
import { ApiError } from '@/services/apiClient';
import { TIMEFRAMES, type Timeframe } from '@/types/market';
import { OPEN_STATUSES } from '@/types/trading';
import { formatInr, formatPrice, formatVolume } from '@/utils/format';

/**
 * The trading terminal for one instrument: price, chart, order book, recent trades, order ticket, watchlist,
 * open orders, balances and holdings. Every number comes from the backend (prices are SIMULATED).
 */
export function TradePage() {
  const symbol = decodeURIComponent(useParams().symbol ?? 'RELIANCE').toUpperCase();
  const isTrader = useAuthStore((s) => s.user?.role === 'USER');
  const [timeframe, setTimeframe] = useState<Timeframe>('5m');
  const [picked, setPicked] = useState<{ price: string; at: number }>();
  useMarketOverview(); // fills the live quote store (watchlist prices)
  const instrument = useInstrument(symbol);
  const { quote, source } = useLiveQuote(symbol);
  const candles = useCandles(symbol, timeframe);
  const book = useOrderBook(symbol);
  const account = useMyAccount();
  const portfolio = usePortfolio();
  const openOrders = useOrders({ status: OPEN_STATUSES, size: 50 });

  if (instrument.error instanceof ApiError && instrument.error.status === 404) {
    return (
      <EmptyState
        title={`Instrument ${symbol} not found`}
        action={<Link to="/instruments" className="text-accent hover:underline">Browse instruments</Link>}
      />
    );
  }

  const holding = portfolio.data?.holdings.find((h) => h.symbol === symbol);
  const bucketSeconds = TIMEFRAMES.find((t) => t.value === timeframe)!.seconds;
  const myOpenOrders = openOrders.data?.content ?? [];

  return (
    <div className="grid gap-3 xl:grid-cols-[220px_minmax(0,1fr)_300px]">
      {/* ---------------- left: watchlist */}
      <Panel title="Watchlist" className="order-3 xl:order-1">
        <WatchlistPanel />
      </Panel>

      {/* ---------------- centre: instrument, chart, book, trades */}
      <div className="order-1 min-w-0 space-y-3 xl:order-2">
        <section aria-label="Instrument" className="flex flex-wrap items-end justify-between gap-3 rounded-sm border border-line bg-surface px-3 py-2">
          <div>
            <div className="flex items-center gap-2">
              <h1 className="text-lg font-bold">{symbol}</h1>
              <WatchStar symbol={symbol} />
              {instrument.data && (
                <span className="text-fg-muted">{instrument.data.name} · {instrument.data.sector}</span>
              )}
            </div>
            <div className="flex items-baseline gap-3">
              <span className="num font-mono text-2xl font-semibold" data-testid="last-price">
                {quote ? `₹${formatPrice(quote.lastPrice)}` : '—'}
              </span>
              {quote && <PriceChange change={quote.change} changePercent={quote.changePercent} />}
            </div>
          </div>
          <div className="flex flex-col items-end gap-1">
            <DataSourceBadge fallbackSource={source ?? candles.data?.source} fallbackAsOf={quote?.timestamp} />
            {quote && (
              <span className="num font-mono text-[11px] text-fg-muted">
                O {formatPrice(quote.open)} · H {formatPrice(quote.high)} · L {formatPrice(quote.low)} · Vol {formatVolume(quote.volume)}
              </span>
            )}
          </div>
        </section>

        <Panel
          title="Chart"
          actions={
            <Segmented
              label="Timeframe"
              value={timeframe}
              onChange={setTimeframe}
              options={TIMEFRAMES.map((t) => ({ value: t.value, label: t.label }))}
            />
          }
        >
          <div className="h-[340px]">
            {candles.error && !candles.data ? (
              <ErrorState error={candles.error} onRetry={() => candles.refetch()} />
            ) : candles.data ? (
              <CandlestickChart
                candles={candles.data.candles}
                bucketSeconds={bucketSeconds}
                livePrice={quote?.lastPrice}
                liveTimestamp={quote?.timestamp}
              />
            ) : (
              <div role="status" className="h-full animate-pulse rounded-sm bg-surface-2"><span className="sr-only">Loading chart</span></div>
            )}
          </div>
        </Panel>

        <div className="grid gap-3 md:grid-cols-2">
          <Panel title="Order book">
            <OrderBookPanel symbol={symbol} onPickPrice={(price) => setPicked({ price, at: Date.now() })} />
          </Panel>
          <Panel title="Recent trades">
            <RecentTradesPanel symbol={symbol} />
          </Panel>
        </div>

        {isTrader && (
          <Panel
            title={`Open orders (${myOpenOrders.length})`}
            actions={<Link to="/orders" className="text-[11px] text-accent hover:underline">All orders</Link>}
          >
            {openOrders.data === undefined ? (
              openOrders.error ? <ErrorState error={openOrders.error} onRetry={() => openOrders.refetch()} /> : null
            ) : myOpenOrders.length === 0 ? (
              <EmptyState title="No open orders" hint="Limit orders that are not filled immediately wait here." />
            ) : (
              <OrdersTable orders={myOpenOrders} cancellable compact />
            )}
          </Panel>
        )}
      </div>

      {/* ---------------- right: ticket, balances, holdings */}
      <div className="order-2 space-y-3 xl:order-3">
        {isTrader ? (
          <>
            <Panel title="Place order">
              {instrument.data ? (
                <OrderForm
                  key={symbol}
                  symbol={symbol}
                  tickSize={instrument.data.tickSize}
                  lotSize={instrument.data.lotSize}
                  bestBid={book.data?.bestBid}
                  bestAsk={book.data?.bestAsk}
                  lastPrice={quote?.lastPrice}
                  availableCash={account.data?.availableBalance}
                  availableShares={holding?.availableQuantity ?? (portfolio.data ? 0 : undefined)}
                  pickedPrice={picked}
                />
              ) : instrument.error ? (
                <ErrorState error={instrument.error} onRetry={() => instrument.refetch()} />
              ) : (
                <p role="status" className="text-fg-muted">Loading…</p>
              )}
            </Panel>
            <Panel title="Funds">
              <dl className="space-y-1 text-[12px]">
                <Funds label="Available cash" value={formatInr(account.data?.availableBalance)} strong />
                <Funds label="Reserved for open orders" value={formatInr(account.data?.reservedBalance)} />
                <Funds label={`${symbol} held`} value={holding ? `${holding.quantity} (${holding.reservedQuantity} reserved)` : '0'} />
              </dl>
            </Panel>
            <Panel title="Holdings" actions={<Link to="/portfolio" className="text-[11px] text-accent hover:underline">Portfolio</Link>}>
              {portfolio.data === undefined ? (
                portfolio.error ? <ErrorState error={portfolio.error} onRetry={() => portfolio.refetch()} /> : null
              ) : portfolio.data.holdings.length === 0 ? (
                <EmptyState title="No holdings yet" />
              ) : (
                <HoldingsTable holdings={portfolio.data.holdings} compact />
              )}
            </Panel>
          </>
        ) : (
          <Panel title="Place order">
            <p className="text-fg-muted">Administrator accounts monitor the platform and cannot trade.</p>
          </Panel>
        )}
      </div>
    </div>
  );
}

function Funds({ label, value, strong = false }: { label: string; value: string; strong?: boolean }) {
  return (
    <div className="flex justify-between gap-3">
      <dt className="text-fg-muted">{label}</dt>
      <dd className={`num font-mono ${strong ? 'font-semibold text-fg' : ''}`}>{value}</dd>
    </div>
  );
}
