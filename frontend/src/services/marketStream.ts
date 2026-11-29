import { Client, ReconnectionTimeMode, type IFrame, type StompSubscription } from '@stomp/stompjs';
import { useMarketStore } from '@/stores/marketStore';
import { useAuthStore } from '@/stores/authStore';
import { refreshSession } from '@/services/apiClient';
import type { QuotesMessage } from '@/types/market';

/**
 * The single real-time connection (STOMP over WebSocket) of a signed-in browser tab.
 *
 * - Authenticates with the access token in the CONNECT frame. Before every (re)connect the token is checked and
 *   refreshed first if it expires within a minute (the server closes connections whose token expired).
 * - Reconnects automatically with exponential back-off (1 s, 2 s, 4 s ... max 30 s) and re-subscribes everything.
 * - Heartbeats both ways (10 s) so a dead connection (Wi-Fi lost, laptop asleep) is noticed quickly.
 * - Public streams: quotes, and per-instrument order book / trades (subscribed while a screen needs them).
 * - Private queues: this user's orders, fills and balance. The server routes them to this user's connections
 *   only; the client cannot even name another user's queue.
 */

export const QUOTES_TOPIC = '/topic/market/quotes';
export const USER_QUEUES = { orders: '/user/queue/orders', trades: '/user/queue/trades', balance: '/user/queue/balance' } as const;
const SUPPORTED_VERSION = 1;

type FrameListener = (body: unknown) => void;

let client: Client | null = null;
/** destination -> listeners. Kept across reconnects; (re)subscribed whenever the connection opens. */
const listeners = new Map<string, Set<FrameListener>>();
const subscriptions = new Map<string, StompSubscription>();

function webSocketUrl(): string {
  const configured: string | undefined = import.meta.env.VITE_WS_URL;
  if (configured) return configured;
  const protocol = window.location.protocol === 'https:' ? 'wss' : 'ws';
  return `${protocol}://${window.location.host}/ws`;
}

/** Validates and applies one quotes frame. Unknown types/versions are ignored, not misinterpreted. */
export function handleQuotesFrame(body: string): boolean {
  let message: QuotesMessage;
  try {
    message = JSON.parse(body) as QuotesMessage;
  } catch {
    return false;
  }
  if (message.type !== 'QUOTES' || message.version !== SUPPORTED_VERSION || !Array.isArray(message.quotes)) {
    return false;
  }
  useMarketStore.getState().applyUpdate(message);
  return true;
}

/** Parses a frame and checks its version; returns undefined for anything this client does not understand. */
export function parseVersioned(body: string): { type?: string } | undefined {
  try {
    const message = JSON.parse(body) as { type?: string; version?: number };
    return message.version === SUPPORTED_VERSION ? message : undefined;
  } catch {
    return undefined;
  }
}

/** Seconds until the JWT expires (read from its payload; the signature is the server's business). */
export function secondsUntilExpiry(token: string, nowMs = Date.now()): number {
  try {
    const payload = JSON.parse(atob(token.split('.')[1]!.replace(/-/g, '+').replace(/_/g, '/'))) as { exp?: number };
    return payload.exp === undefined ? 0 : payload.exp - nowMs / 1000;
  } catch {
    return 0;
  }
}

async function freshToken(): Promise<string | null> {
  const token = useAuthStore.getState().accessToken;
  if (token && secondsUntilExpiry(token) > 60) return token;
  return (await refreshSession()) ? useAuthStore.getState().accessToken : null;
}

function subscribeOnServer(destination: string) {
  if (!client?.connected || subscriptions.has(destination)) return;
  const sub = client.subscribe(destination, (frame) => {
    if (destination === QUOTES_TOPIC) {
      handleQuotesFrame(frame.body);
      return;
    }
    const message = parseVersioned(frame.body);
    if (!message) return;
    listeners.get(destination)?.forEach((l) => l(message));
  });
  subscriptions.set(destination, sub);
}

/**
 * Listens to a destination for as long as the returned function is not called. Safe to call while
 * disconnected: the subscription is made (again) whenever the connection opens.
 */
export function subscribe(destination: string, listener: FrameListener): () => void {
  let set = listeners.get(destination);
  if (!set) {
    set = new Set();
    listeners.set(destination, set);
  }
  set.add(listener);
  subscribeOnServer(destination);
  return () => {
    const current = listeners.get(destination);
    current?.delete(listener);
    if (current && current.size === 0) {
      listeners.delete(destination);
      subscriptions.get(destination)?.unsubscribe();
      subscriptions.delete(destination);
    }
  };
}

/** Opens the stream (idempotent). */
export function connectMarketStream(): void {
  if (client) return;
  useMarketStore.getState().setStream('connecting');
  const c = new Client({
    brokerURL: webSocketUrl(),
    reconnectDelay: 1000,
    maxReconnectDelay: 30_000,
    reconnectTimeMode: ReconnectionTimeMode.EXPONENTIAL,
    heartbeatIncoming: 10_000,
    heartbeatOutgoing: 10_000,
    beforeConnect: async (self) => {
      const token = await freshToken();
      if (!token) {
        // Signed out meanwhile: stop trying. (The session hook disconnects us anyway.)
        void self.deactivate();
        return;
      }
      self.connectHeaders = { Authorization: `Bearer ${token}` };
    },
    onConnect: () => {
      subscriptions.clear(); // server-side subscriptions died with the old connection
      useMarketStore.getState().setStream('connected');
      subscribeOnServer(QUOTES_TOPIC);
      for (const destination of listeners.keys()) subscribeOnServer(destination);
    },
    onWebSocketClose: () => {
      subscriptions.clear();
      if (client) useMarketStore.getState().setStream('connecting');
    },
    onStompError: (frame: IFrame) => {
      useMarketStore.getState().setStream('connecting');
      console.warn('Real-time connection refused:', frame.headers.message);
    },
  });
  client = c;
  c.activate();
}

export function disconnectMarketStream(): void {
  const current = client;
  client = null;
  subscriptions.clear();
  void current?.deactivate();
  useMarketStore.getState().setStream('disconnected');
}

/** For tests. */
export function resetStreamForTests(): void {
  disconnectMarketStream();
  listeners.clear();
}
