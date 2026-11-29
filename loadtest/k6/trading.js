// EXCHANGE PRO load test (k6). Two concurrent workloads for 2 minutes:
//   browse: 20 virtual users reading market data, order books, trades and searching instruments
//   trade : 8 traders placing and cancelling limit orders, plus occasional small market buys
//           (each stays under the per-user order rate limit: ~4 requests/s)
//
// Run against the Docker deployment (docker compose --profile app up -d):
//   docker run --rm -i -e BASE_URL=http://host.docker.internal:8180 grafana/k6:1.1.0 run - < loadtest/k6/trading.js
//
// Registrations are rate-limited per IP (10 at once): setup() registers ONE account shared by the readers, and each
// trader VU registers its own account on its first iteration (8 + 1 registrations). A trader must never share
// its account with another VU, or together they exceed that account's order rate limit.
import http from 'k6/http';
import { check, sleep } from 'k6';
import { Counter, Trend } from 'k6/metrics';

const BASE = __ENV.BASE_URL || 'http://localhost:8180';
const TRADERS = 8;
const SYMBOLS = ['RELIANCE', 'TCS', 'INFY', 'HDFCBANK', 'ITC', 'SBIN', 'LT', 'WIPRO'];

const placeLatency = new Trend('order_place_ms', true);
const rejected = new Counter('orders_rejected');

export const options = {
  scenarios: {
    browse: { executor: 'constant-vus', vus: 20, duration: '2m', exec: 'browse' },
    trade: { executor: 'constant-vus', vus: TRADERS, duration: '2m', exec: 'trade' },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],                 // fewer than 1 % failed requests
    'http_req_duration{scenario:browse}': ['p(95)<500'],
    order_place_ms: ['p(95)<800'],
    checks: ['rate>0.99'],
  },
};

const json = (token) => ({
  headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) },
});

function register(name) {
  const res = http.post(`${BASE}/api/v1/auth/register`, JSON.stringify({
    email: `k6-${Date.now()}-${name}-${Math.floor(Math.random() * 1e9)}@example.com`, password: 'Password123',
    displayName: `Load ${name}`,
  }), json());
  check(res, { registered: (r) => r.status === 201 });
  return res.json('accessToken');
}

export function setup() {
  return { readerToken: register('reader') };
}

let myToken; // per VU: each trader VU has its own account

function uuid() {
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, (c) => {
    const r = (Math.random() * 16) | 0;
    return (c === 'x' ? r : (r & 0x3) | 0x8).toString(16);
  });
}

export function browse(data) {
  const token = data.readerToken;
  const symbol = SYMBOLS[Math.floor(Math.random() * SYMBOLS.length)];
  const p = json(token);
  check(http.get(`${BASE}/api/v1/market/overview`, p), { 'overview 200': (r) => r.status === 200 });
  check(http.get(`${BASE}/api/v1/market/orderbook/${symbol}?depth=10`, p), { 'book 200': (r) => r.status === 200 });
  check(http.get(`${BASE}/api/v1/market/trades/${symbol}?limit=30`, p), { 'trades 200': (r) => r.status === 200 });
  check(http.get(`${BASE}/api/v1/instruments?query=${symbol.slice(0, 3)}&size=8`, p), { 'search 200': (r) => r.status === 200 });
  sleep(1);
}

export function trade() {
  if (!myToken) myToken = register(`trader-${__VU}`);
  const token = myToken;
  const symbol = SYMBOLS[Math.floor(Math.random() * SYMBOLS.length)];
  const headers = { ...json(token).headers, 'Idempotency-Key': uuid() };

  // A resting limit order far below the market (does not fill), then its cancellation.
  const placed = http.post(`${BASE}/api/v1/orders`, JSON.stringify({
    symbol, side: 'BUY', type: 'LIMIT', quantity: 1, limitPrice: '1.00',
  }), { headers });
  placeLatency.add(placed.timings.duration);
  if (check(placed, { 'limit placed 201': (r) => r.status === 201 })) {
    const id = placed.json('orderId');
    check(http.del(`${BASE}/api/v1/orders/${id}`, null, json(token)), { 'cancelled 200': (r) => r.status === 200 });
  }

  // Now and then a small market buy that executes against the simulated market maker.
  if (Math.random() < 0.15) {
    const res = http.post(`${BASE}/api/v1/orders`, JSON.stringify({ symbol: 'ITC', side: 'BUY', type: 'MARKET', quantity: 1 }),
      { headers: { ...json(token).headers, 'Idempotency-Key': uuid() } });
    placeLatency.add(res.timings.duration);
    check(res, { 'market order 201': (r) => r.status === 201 });
    if (res.status === 201 && res.json('status') === 'REJECTED') rejected.add(1);
  }
  check(http.get(`${BASE}/api/v1/portfolio`, json(token)), { 'portfolio 200': (r) => r.status === 200 });
  sleep(0.5);
}
