import { useEffect } from 'react';
import { subscribe, USER_QUEUES } from '@/services/marketStream';
import { queryClient } from '@/services/queryClient';
import { useAuthStore } from '@/stores/authStore';
import { toast } from '@/stores/toastStore';
import { accountQueryKey } from '@/hooks/useAccount';
import { formatPrice } from '@/utils/format';
import type { Account } from '@/types/account';

/** Pushed by the server on /user/queue/trades (one of this user's orders executed). */
export interface FillMessage {
  type: 'FILL';
  version: 1;
  tradeId: string;
  orderId: string;
  symbol: string;
  side: 'BUY' | 'SELL';
  price: string;
  quantity: number;
  liquidity: 'MAKER' | 'TAKER';
  executedAt: string;
}

export interface BalanceMessage {
  type: 'BALANCE';
  version: 1;
  availableBalance: string;
  reservedBalance: string;
  totalBalance: string;
  occurredAt: string;
}

const invalidate = (...keys: unknown[][]) => keys.forEach((queryKey) => void queryClient.invalidateQueries({ queryKey }));

/** Applies one private push. Exported for tests. */
export function handleUserMessage(queue: keyof typeof USER_QUEUES, message: unknown, userId: string | undefined) {
  const m = message as { type?: string };
  if (queue === 'orders' && m.type === 'ORDER') {
    invalidate(['orders'], ['portfolio']);
  } else if (queue === 'trades' && m.type === 'FILL') {
    const fill = message as FillMessage;
    invalidate(['trades'], ['portfolio'], ['notifications'], ['orders']);
    // The incoming (TAKER) side already got its result from the order form; a resting (MAKER) order filled
    // later is news.
    if (fill.liquidity === 'MAKER') {
      toast.success('Order executed', `${fill.side === 'BUY' ? 'Bought' : 'Sold'} ${fill.quantity} ${fill.symbol} at ₹${formatPrice(fill.price)}`);
    }
  } else if (queue === 'balance' && m.type === 'BALANCE') {
    const b = message as BalanceMessage;
    queryClient.setQueryData<Account>(accountQueryKey(userId), (old) =>
      old ? { ...old, availableBalance: b.availableBalance, reservedBalance: b.reservedBalance, totalBalance: b.totalBalance } : old,
    );
    invalidate(['portfolio'], ['ledger']);
  }
}

/** Subscribes this tab to the signed-in trader's private queues. Mount once (App). */
export function useUserStreams() {
  const user = useAuthStore((s) => s.user);
  const userId = user?.id;
  const isTrader = user?.role === 'USER';
  useEffect(() => {
    if (!isTrader) return;
    const unsubscribers = (Object.keys(USER_QUEUES) as (keyof typeof USER_QUEUES)[]).map((queue) =>
      subscribe(USER_QUEUES[queue], (message) => handleUserMessage(queue, message, userId)),
    );
    return () => unsubscribers.forEach((u) => u());
  }, [isTrader, userId]);
}
