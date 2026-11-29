import type { Page } from '@/types/market';
import type { UserProfile } from '@/types/auth';
import type { Instrument } from '@/types/market';
import { apiRequest } from './apiClient';

const enc = encodeURIComponent;

function q(params: Record<string, string | number | undefined>): string {
  const s = new URLSearchParams();
  for (const [k, v] of Object.entries(params)) if (v !== undefined && v !== '') s.set(k, String(v));
  const out = s.toString();
  return out ? `?${out}` : '';
}

export interface AdminInstrument extends Instrument {
  tradingEnabled: boolean;
}

export interface AdminOrder {
  orderId: string;
  symbol: string;
  side: 'BUY' | 'SELL';
  type: 'MARKET' | 'LIMIT';
  quantity: number;
  limitPrice?: string;
  status: string;
  filledQuantity: number;
  cancelledQuantity: number;
  reservedAmount: string;
  rejectReason?: string;
  accountId: string;
  accountKind: 'USER' | 'MARKET_MAKER';
  trader: string;
  email: string;
  createdAt: string;
}

export interface AdminTrade {
  tradeId: string;
  symbol: string;
  price: string;
  quantity: number;
  value: string;
  takerSide: 'BUY' | 'SELL';
  buyer: string;
  seller: string;
  buyOrderId: string;
  sellOrderId: string;
  engineSequence: number;
  executedAt: string;
}

export interface SystemOverview {
  asOf: string;
  status: string;
  components: Record<string, string>;
  trading: {
    engineRunning: boolean;
    instruments: number;
    tradingHalted: string[];
    openOrders: number;
    outboxPending: number;
    outboxOldestPendingSeconds: number;
    webSocketSessions: number;
    pricesAsOf?: string;
  };
  activity: { users: number; disabledUsers: number; tradingAccounts: number; ordersToday: number; tradesToday: number; turnoverToday: string };
  runtime: { uptimeSeconds: number; heapUsedMb: number; heapMaxMb: number; threads: number; processors: number; javaVersion: string };
}

export interface Reconciliation {
  consistent: boolean;
  checkedAt: string;
  accountsChecked: number;
  positionsChecked: number;
  ledgerGrandTotal: string;
  totalMoneyIssued: string;
  unbalancedTransactions: number;
  problems: string[];
}

export interface AuditEvent {
  id: string;
  occurredAt: string;
  actorUserId?: string;
  accountId?: string;
  action: string;
  entityType: string;
  entityId?: string;
  correlationId?: string;
  details: Record<string, unknown>;
}

export const adminApi = {
  system: (signal?: AbortSignal) => apiRequest<SystemOverview>('/api/v1/admin/system', { signal }),
  reconciliation: (signal?: AbortSignal) => apiRequest<Reconciliation>('/api/v1/admin/ledger/reconciliation', { signal }),
  users: (query: string, page: number, signal?: AbortSignal) =>
    apiRequest<Page<UserProfile>>(`/api/v1/admin/users${q({ query, page, size: 20 })}`, { signal }),
  setUserEnabled: (userId: string, enabled: boolean) =>
    apiRequest<UserProfile>(`/api/v1/admin/users/${enc(userId)}`, { method: 'PATCH', body: { enabled } }),
  instruments: (signal?: AbortSignal) => apiRequest<AdminInstrument[]>('/api/v1/admin/instruments', { signal }),
  setTradingEnabled: (symbol: string, tradingEnabled: boolean) =>
    apiRequest<AdminInstrument>(`/api/v1/admin/instruments/${enc(symbol)}`, { method: 'PATCH', body: { tradingEnabled } }),
  orders: (f: { symbol?: string; status?: string; trader?: string; page: number }, signal?: AbortSignal) =>
    apiRequest<Page<AdminOrder>>(`/api/v1/admin/orders${q({ ...f, size: 25 })}`, { signal }),
  trades: (f: { symbol?: string; page: number }, signal?: AbortSignal) =>
    apiRequest<Page<AdminTrade>>(`/api/v1/admin/trades${q({ ...f, size: 25 })}`, { signal }),
  audit: (page: number, signal?: AbortSignal) =>
    apiRequest<Page<AuditEvent>>(`/api/v1/admin/audit${q({ page, size: 25 })}`, { signal }),
};
