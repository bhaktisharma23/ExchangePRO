import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { tradingApi, type OrderQuery } from '@/services/tradingApi';
import { ApiError } from '@/services/apiClient';
import { useAuthStore } from '@/stores/authStore';
import type { Order, PlaceOrderRequest, WatchlistItem } from '@/types/trading';

/**
 * Data hooks for trading screens. Every query key includes the user id, so cached data can never be shown to
 * the next user who signs in on the same browser.
 *
 * Until real-time order and book updates arrive over WebSocket (Phase 8), these poll at short intervals.
 */
function useUserKey() {
  return useAuthStore((s) => s.user?.id);
}

/** Like useUserKey, but undefined for administrators, who have no trading account (their queries stay idle). */
function useTraderKey() {
  return useAuthStore((s) => (s.user?.role === 'USER' ? s.user.id : undefined));
}

export const POLL = { book: 2_000, recentTrades: 3_000, orders: 5_000, portfolio: 10_000, notifications: 15_000 };

export function usePortfolio() {
  const user = useTraderKey();
  return useQuery({
    queryKey: ['portfolio', user],
    queryFn: ({ signal }) => tradingApi.getPortfolio(signal),
    enabled: user !== undefined,
    refetchInterval: POLL.portfolio,
  });
}

export function useOrders(query: OrderQuery, poll = true) {
  const user = useTraderKey();
  return useQuery({
    queryKey: ['orders', user, query],
    queryFn: ({ signal }) => tradingApi.listOrders(query, signal),
    enabled: user !== undefined,
    refetchInterval: poll ? POLL.orders : false,
    placeholderData: keepPreviousData,
  });
}

export function useUserTrades(query: { symbol?: string; page?: number; size?: number }) {
  const user = useTraderKey();
  return useQuery({
    queryKey: ['trades', user, query],
    queryFn: ({ signal }) => tradingApi.listTrades(query, signal),
    enabled: user !== undefined,
    refetchInterval: POLL.orders,
    placeholderData: keepPreviousData,
  });
}

export function useOrderBook(symbol: string, depth = 10) {
  return useQuery({
    queryKey: ['market', 'orderbook', symbol, depth],
    queryFn: ({ signal }) => tradingApi.getOrderBook(symbol, depth, signal),
    refetchInterval: POLL.book,
    enabled: symbol !== '',
  });
}

export function useRecentTrades(symbol: string, limit = 30) {
  return useQuery({
    queryKey: ['market', 'trades', symbol, limit],
    queryFn: ({ signal }) => tradingApi.getRecentTrades(symbol, limit, signal),
    refetchInterval: POLL.recentTrades,
    enabled: symbol !== '',
  });
}

export function useLedger(page: number) {
  const user = useTraderKey();
  return useQuery({
    queryKey: ['ledger', user, page],
    queryFn: ({ signal }) => tradingApi.getLedger(page, 25, signal),
    enabled: user !== undefined,
    placeholderData: keepPreviousData,
  });
}

/** After anything that changes money or orders, refresh everything that shows them. */
function useInvalidateTrading() {
  const client = useQueryClient();
  return () => {
    for (const key of [['orders'], ['trades'], ['portfolio'], ['account'], ['ledger'], ['market', 'orderbook'],
      ['market', 'trades'], ['notifications']]) {
      void client.invalidateQueries({ queryKey: key });
    }
  };
}

export interface PlaceOrderVariables {
  request: PlaceOrderRequest;
  /** Generated once per order the user submits; reused by retries so the order is never placed twice. */
  idempotencyKey: string;
}

/** Retry only when the outcome is unknown (no response, or the engine was busy), with the SAME key. */
function isRetryable(error: unknown) {
  return error instanceof ApiError && (error.isNetworkError || error.code === 'TRADING_BUSY');
}

export function usePlaceOrder() {
  const invalidate = useInvalidateTrading();
  return useMutation<Order, unknown, PlaceOrderVariables>({
    mutationFn: ({ request, idempotencyKey }) => tradingApi.placeOrder(request, idempotencyKey),
    retry: (count, error) => count < 2 && isRetryable(error),
    retryDelay: (attempt) => 500 * 2 ** attempt,
    onSettled: invalidate,
  });
}

export function useCancelOrder() {
  const invalidate = useInvalidateTrading();
  return useMutation<Order, unknown, string>({
    mutationFn: (orderId) => tradingApi.cancelOrder(orderId),
    onSettled: invalidate,
  });
}

// ------------------------------------------------------------------ watchlist

export function useWatchlist() {
  const user = useUserKey();
  return useQuery({
    queryKey: ['watchlist', user],
    queryFn: ({ signal }) => tradingApi.getWatchlist(signal),
    enabled: user !== undefined,
    staleTime: 60_000,
  });
}

/** Adds or removes a symbol. The list updates immediately and rolls back if the server refuses. */
export function useToggleWatchlist() {
  const client = useQueryClient();
  const user = useUserKey();
  const key = ['watchlist', user];
  return useMutation<WatchlistItem[], unknown, { symbol: string; watched: boolean }, { previous?: WatchlistItem[] }>({
    mutationFn: ({ symbol, watched }) =>
      watched ? tradingApi.removeFromWatchlist(symbol) : tradingApi.addToWatchlist(symbol),
    onMutate: async ({ symbol, watched }) => {
      await client.cancelQueries({ queryKey: key });
      const previous = client.getQueryData<WatchlistItem[]>(key);
      client.setQueryData<WatchlistItem[]>(key, (list = []) =>
        watched ? list.filter((i) => i.symbol !== symbol) : [...list, { symbol, addedAt: new Date().toISOString() }],
      );
      return { previous };
    },
    onError: (_e, _v, context) => client.setQueryData(key, context?.previous),
    onSuccess: (list) => client.setQueryData(key, list),
  });
}

// ------------------------------------------------------------------ notifications

export function useNotifications(enabled: boolean) {
  const user = useUserKey();
  return useQuery({
    queryKey: ['notifications', user, 'list'],
    queryFn: ({ signal }) => tradingApi.listNotifications(false, 15, signal),
    enabled: enabled && user !== undefined,
  });
}

export function useUnreadNotifications() {
  const user = useUserKey();
  const isTrader = useAuthStore((s) => s.user?.role === 'USER');
  return useQuery({
    queryKey: ['notifications', user, 'unread'],
    queryFn: ({ signal }) => tradingApi.unreadNotifications(signal),
    enabled: user !== undefined && isTrader,
    refetchInterval: POLL.notifications,
  });
}

export function useMarkNotificationRead() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: string) => tradingApi.markNotificationRead(id),
    onSettled: () => client.invalidateQueries({ queryKey: ['notifications'] }),
  });
}
