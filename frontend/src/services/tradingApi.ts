import type { Page } from '@/types/market';
import type {
  AppNotification,
  Leaderboard,
  Performance,
  LedgerEntry,
  Order,
  OrderBook,
  OrderStatus,
  PlaceOrderRequest,
  Portfolio,
  PublicTrade,
  UserTrade,
  WatchlistItem,
} from '@/types/trading';
import { apiRequest } from './apiClient';

const enc = encodeURIComponent; // symbols may contain '&' (e.g. M&M)

function query(params: Record<string, string | number | boolean | undefined | string[]>): string {
  const q = new URLSearchParams();
  for (const [k, v] of Object.entries(params)) {
    if (v === undefined || v === '' || (Array.isArray(v) && v.length === 0)) continue;
    q.set(k, Array.isArray(v) ? v.join(',') : String(v));
  }
  const s = q.toString();
  return s ? `?${s}` : '';
}

export interface OrderQuery {
  symbol?: string;
  status?: OrderStatus[];
  page?: number;
  size?: number;
}

export const tradingApi = {
  /**
   * Places an order. `idempotencyKey` must be the SAME for retries of the same order: the server then returns
   * the original order instead of placing a second one.
   */
  placeOrder: (request: PlaceOrderRequest, idempotencyKey: string) =>
    apiRequest<Order>('/api/v1/orders', {
      method: 'POST',
      body: request,
      headers: { 'Idempotency-Key': idempotencyKey },
    }),
  cancelOrder: (orderId: string) => apiRequest<Order>(`/api/v1/orders/${enc(orderId)}`, { method: 'DELETE' }),
  getOrder: (orderId: string, signal?: AbortSignal) =>
    apiRequest<Order>(`/api/v1/orders/${enc(orderId)}`, { signal }),
  listOrders: (q: OrderQuery, signal?: AbortSignal) =>
    apiRequest<Page<Order>>(`/api/v1/orders${query({ symbol: q.symbol, status: q.status, page: q.page, size: q.size })}`, {
      signal,
    }),
  listTrades: (q: { symbol?: string; orderId?: string; page?: number; size?: number }, signal?: AbortSignal) =>
    apiRequest<Page<UserTrade>>(`/api/v1/trades${query(q)}`, { signal }),
  getPortfolio: (signal?: AbortSignal) => apiRequest<Portfolio>('/api/v1/portfolio', { signal }),
  getPerformance: (signal?: AbortSignal) => apiRequest<Performance>('/api/v1/portfolio/performance', { signal }),
  getLeaderboard: (signal?: AbortSignal) => apiRequest<Leaderboard>('/api/v1/leaderboard', { signal }),
  getLedger: (page = 0, size = 50, signal?: AbortSignal) =>
    apiRequest<Page<LedgerEntry>>(`/api/v1/accounts/me/ledger${query({ page, size })}`, { signal }),

  getOrderBook: (symbol: string, depth = 10, signal?: AbortSignal) =>
    apiRequest<OrderBook>(`/api/v1/market/orderbook/${enc(symbol)}?depth=${depth}`, { signal }),
  getRecentTrades: (symbol: string, limit = 30, signal?: AbortSignal) =>
    apiRequest<PublicTrade[]>(`/api/v1/market/trades/${enc(symbol)}?limit=${limit}`, { signal }),

  getWatchlist: (signal?: AbortSignal) => apiRequest<WatchlistItem[]>('/api/v1/watchlist', { signal }),
  addToWatchlist: (symbol: string) => apiRequest<WatchlistItem[]>(`/api/v1/watchlist/${enc(symbol)}`, { method: 'PUT' }),
  removeFromWatchlist: (symbol: string) =>
    apiRequest<WatchlistItem[]>(`/api/v1/watchlist/${enc(symbol)}`, { method: 'DELETE' }),

  listNotifications: (unreadOnly = false, size = 20, signal?: AbortSignal) =>
    apiRequest<Page<AppNotification>>(`/api/v1/notifications${query({ unreadOnly: unreadOnly || undefined, size })}`, {
      signal,
    }),
  unreadNotifications: (signal?: AbortSignal) =>
    apiRequest<{ unread: number }>('/api/v1/notifications/unread-count', { signal }),
  markNotificationRead: (id: string) =>
    apiRequest<AppNotification>(`/api/v1/notifications/${enc(id)}/read`, { method: 'POST' }),
};
