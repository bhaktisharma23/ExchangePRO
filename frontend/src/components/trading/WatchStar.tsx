import { Star } from 'lucide-react';
import { useToggleWatchlist, useWatchlist } from '@/hooks/useTrading';
import { toast } from '@/stores/toastStore';
import { describeError } from '@/utils/apiErrors';

/** Adds/removes a symbol from the user's (server-side) watchlist. */
export function WatchStar({ symbol }: { symbol: string }) {
  const watchlist = useWatchlist();
  const toggle = useToggleWatchlist();
  const watched = watchlist.data?.some((i) => i.symbol === symbol) ?? false;
  return (
    <button
      type="button"
      aria-pressed={watched}
      aria-label={watched ? `Remove ${symbol} from watchlist` : `Add ${symbol} to watchlist`}
      title={watched ? 'Remove from watchlist' : 'Add to watchlist'}
      disabled={!watchlist.data}
      onClick={() =>
        toggle.mutate(
          { symbol, watched },
          { onError: (e) => toast.error('Watchlist not updated', describeError(e)) },
        )
      }
      className="rounded-sm p-0.5 text-fg-muted hover:text-warn disabled:opacity-40"
    >
      <Star className={`h-3.5 w-3.5 ${watched ? 'fill-warn text-warn' : ''}`} aria-hidden />
    </button>
  );
}
