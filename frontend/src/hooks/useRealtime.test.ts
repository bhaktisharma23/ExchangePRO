import { describe, expect, it, beforeEach } from 'vitest';
import { handleUserMessage, type BalanceMessage, type FillMessage } from './useRealtime';
import { mergeBookSnapshot } from './useTrading';
import { parseVersioned, secondsUntilExpiry } from '@/services/marketStream';
import { queryClient } from '@/services/queryClient';
import { accountQueryKey } from './useAccount';
import { useToastStore } from '@/stores/toastStore';
import type { OrderBook } from '@/types/trading';

const USER = 'user-1';

function jwt(payload: object) {
  const b64 = (o: object) => btoa(JSON.stringify(o)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  return `${b64({ alg: 'HS256' })}.${b64(payload)}.signature`;
}

const fill = (liquidity: 'MAKER' | 'TAKER'): FillMessage => ({
  type: 'FILL', version: 1, tradeId: 't', orderId: 'o', symbol: 'TCS', side: 'SELL', price: '3473.0000', quantity: 5,
  liquidity, executedAt: '2026-11-29T10:00:00Z',
});

describe('real-time messages', () => {
  beforeEach(() => {
    queryClient.clear();
    useToastStore.setState({ toasts: [] });
  });

  it('applies a pushed balance to the cached account immediately', () => {
    queryClient.setQueryData(accountQueryKey(USER), {
      accountId: 'a', currency: 'INR', availableBalance: '100000.0000', reservedBalance: '0.0000', totalBalance: '100000.0000',
    });
    const balance: BalanceMessage = {
      type: 'BALANCE', version: 1, availableBalance: '98000.0000', reservedBalance: '2000.0000', totalBalance: '100000.0000',
      occurredAt: '2026-11-29T10:00:00Z',
    };

    handleUserMessage('balance', balance, USER);

    expect(queryClient.getQueryData(accountQueryKey(USER))).toMatchObject({ availableBalance: '98000.0000', reservedBalance: '2000.0000' });
  });

  it('announces a resting (maker) order that executed, but not the taker side the order form already showed', () => {
    handleUserMessage('trades', fill('TAKER'), USER);
    expect(useToastStore.getState().toasts).toHaveLength(0);

    handleUserMessage('trades', fill('MAKER'), USER);
    expect(useToastStore.getState().toasts[0]).toMatchObject({ title: 'Order executed', message: 'Sold 5 TCS at ₹3,473.00' });
  });

  it('refreshes orders when an order update arrives', async () => {
    queryClient.setQueryData(['orders', USER, {}], { content: [] });
    handleUserMessage('orders', { type: 'ORDER', version: 1 }, USER);
    expect(queryClient.getQueryState(['orders', USER, {}])?.isInvalidated).toBe(true);
  });

  it('ignores messages of an unknown version or format', () => {
    expect(parseVersioned('{"type":"FILL","version":2}')).toBeUndefined();
    expect(parseVersioned('nonsense')).toBeUndefined();
    expect(parseVersioned('{"type":"FILL","version":1}')).toEqual({ type: 'FILL', version: 1 });
  });

  it('knows when the access token needs refreshing before (re)connecting', () => {
    const now = Date.parse('2026-11-29T10:00:00Z');
    expect(secondsUntilExpiry(jwt({ exp: now / 1000 + 900 }), now)).toBe(900);
    expect(secondsUntilExpiry(jwt({ exp: now / 1000 - 5 }), now)).toBeLessThan(0);
    expect(secondsUntilExpiry('garbage', now)).toBe(0);
  });

  it('keeps the newer order-book snapshot when pushes and REST responses cross', () => {
    const book = (sequence: number, levels: number): OrderBook => ({
      symbol: 'TCS', sequence, asOf: '', bids: Array.from({ length: levels }, (_, i) => ({ price: `${100 - i}.0000`, quantity: 1, orders: 1 })), asks: [],
    });
    expect(mergeBookSnapshot(book(10, 1), book(9, 1), 10).sequence).toBe(10); // late, older push ignored
    expect(mergeBookSnapshot(book(10, 1), book(11, 15), 10)).toMatchObject({ sequence: 11 });
    expect(mergeBookSnapshot(undefined, book(11, 15), 10).bids).toHaveLength(10); // trimmed to the shown depth
  });
});
