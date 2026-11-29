import { useOrderBook } from '@/hooks/useTrading';
import { ErrorState, SkeletonRows } from '@/components/ui/States';
import { formatPrice, formatVolume } from '@/utils/format';
import type { BookLevel } from '@/types/trading';

interface OrderBookPanelProps {
  symbol: string;
  depth?: number;
  /** Clicking a price level hands its price to the order form. */
  onPickPrice?: (price: string) => void;
}

/**
 * Market depth from the real matching engine: asks above (lowest nearest the spread), bids below. Bars show each
 * level's size relative to the largest visible level. Orders come from users and the SIMULATED market maker.
 */
export function OrderBookPanel({ symbol, depth = 10, onPickPrice }: OrderBookPanelProps) {
  const book = useOrderBook(symbol, depth);

  if (!book.data) {
    return book.error ? <ErrorState error={book.error} onRetry={() => book.refetch()} /> : <SkeletonRows rows={8} label="Loading order book" />;
  }
  const { bids, asks, spread } = book.data;
  if (bids.length === 0 && asks.length === 0) {
    return <p className="py-6 text-center text-fg-muted">No orders in the book yet.</p>;
  }
  const max = Math.max(1, ...bids.map((l) => l.quantity), ...asks.map((l) => l.quantity));

  return (
    <div className="text-[12px]">
      <div className="grid grid-cols-3 pb-1 text-[10px] uppercase tracking-wider text-fg-muted">
        <span>Price</span>
        <span className="text-right">Qty</span>
        <span className="text-right">Orders</span>
      </div>
      <table className="w-full" aria-label={`Order book ${symbol}`}>
        <tbody>
          {[...asks].reverse().map((l) => (
            <LevelRow key={`a${l.price}`} level={l} side="ask" max={max} onPick={onPickPrice} />
          ))}
          <tr>
            <td colSpan={3} className="border-y border-line py-1 text-center text-fg-muted">
              Spread {spread ? formatPrice(spread) : '—'}
            </td>
          </tr>
          {bids.map((l) => (
            <LevelRow key={`b${l.price}`} level={l} side="bid" max={max} onPick={onPickPrice} />
          ))}
        </tbody>
      </table>
    </div>
  );
}

function LevelRow({ level, side, max, onPick }: {
  level: BookLevel;
  side: 'bid' | 'ask';
  max: number;
  onPick?: (price: string) => void;
}) {
  const width = `${Math.round((level.quantity / max) * 100)}%`;
  const color = side === 'bid' ? 'text-up' : 'text-down';
  const bar = side === 'bid' ? 'bg-up/10' : 'bg-down/10';
  return (
    <tr className="relative">
      <td className="relative py-0.5" colSpan={3}>
        <span aria-hidden className={`absolute inset-y-0 right-0 ${bar}`} style={{ width }} />
        <button
          type="button"
          onClick={() => onPick?.(level.price)}
          disabled={!onPick}
          aria-label={`${side === 'bid' ? 'Bid' : 'Ask'} ${formatPrice(level.price)}, ${level.quantity} shares. Use this price`}
          className="relative grid w-full grid-cols-3 text-left hover:bg-surface-3 disabled:cursor-default disabled:hover:bg-transparent"
        >
          <span className={`num font-mono ${color}`}>{formatPrice(level.price)}</span>
          <span className="num text-right font-mono">{formatVolume(level.quantity)}</span>
          <span className="num text-right font-mono text-fg-muted">{level.orders}</span>
        </button>
      </td>
    </tr>
  );
}
