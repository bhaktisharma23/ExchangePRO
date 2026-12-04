// EXCHANGE PRO end-to-end verification against a RUNNING deployment.
//
//   node scripts/e2e/verify.mjs                      (defaults: http://localhost:8088, admin from .env)
//   BASE_URL=http://localhost:8088 ADMIN_EMAIL=... ADMIN_PASSWORD=... node scripts/e2e/verify.mjs
//
// Walks through the whole product as real users would: registration and login, virtual account, stock
// exploration, order placement and matching, a partial fill, cancellation, ledger and portfolio arithmetic,
// real-time pushes, isolation between users, idempotency and the admin functions. Prints PASS/FAIL per check
// and exits with code 1 if anything failed. Needs: Node 22+, frontend dependencies installed (uses @stomp/stompjs).
import { createRequire } from 'node:module';
import { readFileSync, existsSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';

const root = join(dirname(fileURLToPath(import.meta.url)), '..', '..');
const require = createRequire(join(root, 'frontend', 'package.json'));
const { Client } = require('@stomp/stompjs');

// ---------------------------------------------------------------- configuration
function dotenv() {
  const file = join(root, '.env');
  if (!existsSync(file)) return {};
  return Object.fromEntries(readFileSync(file, 'utf8').split(/\r?\n/)
    .filter((l) => /^[A-Z0-9_]+=/.test(l)).map((l) => [l.slice(0, l.indexOf('=')), l.slice(l.indexOf('=') + 1)]));
}
const env = { ...dotenv(), ...process.env };
const BASE = env.BASE_URL || 'http://localhost:8088';
const WS = BASE.replace(/^http/, 'ws') + '/ws';
const SYMBOL = env.E2E_SYMBOL || 'TCS';

// ---------------------------------------------------------------- tiny test harness
let failures = 0;
let passes = 0;
function check(name, ok, detail = '') {
  if (ok) passes++;
  else failures++;
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? `  (${detail})` : ''}`);
  return ok;
}
const section = (title) => console.log(`\n== ${title}`);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const units = (s) => { // exact decimal -> BigInt of 1/10000
  const [w, f = ''] = String(s).split('.');
  const neg = w.startsWith('-');
  const v = BigInt(neg ? w.slice(1) : w) * 10000n + BigInt((f + '0000').slice(0, 4));
  return neg ? -v : v;
};
const fmt = (u) => `${u < 0n ? '-' : ''}${(u < 0n ? -u : u) / 10000n}.${String((u < 0n ? -u : u) % 10000n).padStart(4, '0')}`;

async function api(method, path, token, body, headers = {}) {
  const res = await fetch(BASE + path, {
    method,
    headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}), ...headers },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await res.text();
  let json;
  try { json = text ? JSON.parse(text) : undefined; } catch { json = text; }
  return { status: res.status, body: json, headers: res.headers };
}
const order = (token, body, key = crypto.randomUUID()) => api('POST', '/api/v1/orders', token, body, { 'Idempotency-Key': key });

async function register(tag) {
  const email = `e2e-${tag}-${Date.now()}-${Math.floor(Math.random() * 1e6)}@example.com`;
  const r = await api('POST', '/api/v1/auth/register', null, { email, password: 'Password123', displayName: `E2E ${tag}` });
  return { email, status: r.status, token: r.body?.accessToken, user: r.body?.user };
}

function stomp(token) {
  return new Promise((resolve, reject) => {
    const got = { orders: [], trades: [], balance: [] };
    const c = new Client({
      brokerURL: WS, reconnectDelay: 0, connectHeaders: token ? { Authorization: `Bearer ${token}` } : {},
      onConnect: () => {
        c.subscribe('/user/queue/orders', (m) => got.orders.push(JSON.parse(m.body)));
        c.subscribe('/user/queue/trades', (m) => got.trades.push(JSON.parse(m.body)));
        c.subscribe('/user/queue/balance', (m) => got.balance.push(JSON.parse(m.body)));
        resolve({ client: c, got });
      },
      onStompError: (f) => reject(new Error(f.headers.message)),
      onWebSocketClose: () => reject(new Error('closed')),
    });
    c.activate();
    setTimeout(() => reject(new Error('timeout')), 10000);
  });
}

// ---------------------------------------------------------------- the walkthrough
section('Platform');
const health = await api('GET', '/actuator/health');
check('application is UP', health.status === 200 && health.body?.status === 'UP', JSON.stringify(health.body));
const status = await api('GET', '/api/v1/system/status');
check('database migrated to the latest schema version', Number(status.body?.database?.schemaVersion) >= 7,
  `schema v${status.body?.database?.schemaVersion}`);
check('market data mode is SIMULATION', status.body?.marketData?.mode === 'SIMULATION');

section('Registration, login, virtual account');
const A = await register('alice');
const B = await register('bob');
check('registration returns 201 with an access token', A.status === 201 && !!A.token);
const login = await api('POST', '/api/v1/auth/login', null, { email: A.email, password: 'Password123' });
check('login with the same credentials works', login.status === 200 && !!login.body?.accessToken);
check('wrong password is refused', (await api('POST', '/api/v1/auth/login', null, { email: A.email, password: 'Wrong123x' })).status === 401);
const accA = (await api('GET', '/api/v1/accounts/me', A.token)).body;
check('new account holds exactly INR 1,00,000 virtual cash', accA?.availableBalance === '100000.0000' && accA?.reservedBalance === '0.0000',
  `${accA?.availableBalance} / ${accA?.reservedBalance}`);
const ledger0 = (await api('GET', '/api/v1/accounts/me/ledger', A.token)).body?.content ?? [];
check('opening balance is recorded in the ledger', ledger0.some((e) => e.type === 'OPENING_BALANCE' && e.amount === '100000.0000'));
check('a protected endpoint refuses anonymous requests', (await api('GET', '/api/v1/accounts/me')).status === 401);

section('Stock exploration and market data');
const search = (await api('GET', '/api/v1/instruments?query=tata&size=5', A.token)).body;
check('instrument search finds companies by name', (search?.content ?? []).some((i) => i.name.toLowerCase().includes('tata')));
const inst = (await api('GET', `/api/v1/instruments/${SYMBOL}`, A.token)).body;
check(`instrument details for ${SYMBOL}`, inst?.symbol === SYMBOL && inst?.tickSize === '0.0500', `${inst?.name}`);
const overview = (await api('GET', '/api/v1/market/overview', A.token)).body;
check('market overview: 43 quotes labelled SIMULATED DATA', overview?.quotes?.length === 43 && overview?.source?.label === 'SIMULATED DATA');
const candles = (await api('GET', `/api/v1/market/candles/${SYMBOL}?timeframe=1d&limit=30`, A.token)).body;
check('daily candle history exists', (candles?.candles?.length ?? 0) >= 20, `${candles?.candles?.length} candles`);

section('Real-time connection');
let wsA; let wsB;
try {
  await stomp(null);
  check('anonymous WebSocket is refused', false);
} catch (e) {
  check('anonymous WebSocket is refused', /Authentication required|closed/.test(e.message), e.message);
}
try {
  wsA = await stomp(A.token);
  wsB = await stomp(B.token);
  check('authenticated WebSocket connections open', true);
} catch (e) {
  check('authenticated WebSocket connections open', false, e.message);
}
await sleep(500);

section('Order placement, matching engine, partial fill, cancellation');
const book = (await api('GET', `/api/v1/market/orderbook/${SYMBOL}?depth=5`, A.token)).body;
check('order book has simulated market-maker liquidity', !!book?.bestBid && !!book?.bestAsk, `${book?.bestBid} / ${book?.bestAsk}`);
const tick = units('0.05');

// 1) Alice buys 10 shares at market from the simulated market maker.
const buyA = await order(A.token, { symbol: SYMBOL, side: 'BUY', type: 'MARKET', quantity: 10 });
check('market BUY is matched immediately (FILLED)', buyA.status === 201 && buyA.body?.status === 'FILLED',
  `avg ${buyA.body?.averagePrice}`);
const costA = units(buyA.body.averagePrice) * 10n;

// 2) Alice offers her 10 shares inside the spread; Bob bids for 15 at that price:
//    10 trade with Alice (the best price), 5 remain resting -> PARTIALLY_FILLED.
const book2 = (await api('GET', `/api/v1/market/orderbook/${SYMBOL}?depth=5`, A.token)).body;
const sellPrice = units(book2.bestAsk) - tick;
check('spread is wide enough to quote inside it', sellPrice > units(book2.bestBid), `${book2.bestBid} < ${fmt(sellPrice)} < ${book2.bestAsk}`);
const p = fmt(sellPrice).slice(0, -2); // 2 decimals
const sellA = await order(A.token, { symbol: SYMBOL, side: 'SELL', type: 'LIMIT', quantity: 10, limitPrice: p });
check('limit SELL rests in the book (OPEN), shares reserved', sellA.body?.status === 'OPEN');
const key = crypto.randomUUID();
const buyB = await order(B.token, { symbol: SYMBOL, side: 'BUY', type: 'LIMIT', quantity: 15, limitPrice: p }, key);
check('crossing limit BUY is PARTIALLY_FILLED (10 of 15)', buyB.body?.status === 'PARTIALLY_FILLED' && buyB.body?.filledQuantity === 10
  && buyB.body?.openQuantity === 5, `${buyB.body?.status} ${buyB.body?.filledQuantity}/${buyB.body?.quantity}`);
check('trade price is the resting order price (price-time priority)', units(buyB.body?.averagePrice) === sellPrice);
const replay = await order(B.token, { symbol: SYMBOL, side: 'BUY', type: 'LIMIT', quantity: 15, limitPrice: p }, key);
check('retry with the same Idempotency-Key returns the same order, places nothing new',
  replay.status === 200 && replay.body?.orderId === buyB.body?.orderId && replay.headers.get('idempotent-replayed') === 'true');
const sellAfter = (await api('GET', `/api/v1/orders/${sellA.body.orderId}`, A.token)).body;
check("Alice's resting SELL is now FILLED", sellAfter?.status === 'FILLED');

const accB1 = (await api('GET', '/api/v1/accounts/me', B.token)).body;
const reservedB = sellPrice * 5n;
check('remaining 5 shares keep exactly 5 x price reserved', units(accB1.reservedBalance) === reservedB, `${accB1.reservedBalance}`);
const cancel = await api('DELETE', `/api/v1/orders/${buyB.body.orderId}`, B.token);
check('cancellation releases the remainder', cancel.status === 200 && cancel.body?.status === 'CANCELLED' && cancel.body?.cancelledQuantity === 5);
const accB2 = (await api('GET', '/api/v1/accounts/me', B.token)).body;
check("Bob's cash = 1,00,000 - 10 x price exactly, nothing reserved",
  units(accB2.availableBalance) === units('100000') - sellPrice * 10n && accB2.reservedBalance === '0.0000', accB2.availableBalance);

section('Ledger and portfolio');
await sleep(500);
const accA2 = (await api('GET', '/api/v1/accounts/me', A.token)).body;
const expectedA = units('100000') - costA + sellPrice * 10n;
check("Alice's cash = start - purchase cost + sale proceeds", units(accA2.availableBalance) === expectedA, `${accA2.availableBalance} vs ${fmt(expectedA)}`);
const ledgerA = (await api('GET', '/api/v1/accounts/me/ledger?size=200', A.token)).body?.content ?? [];
const sumA = ledgerA.reduce((s, e) => s + units(e.amount), 0n);
check("Alice's ledger lines add up to her balance", sumA === units(accA2.totalBalance), `${fmt(sumA)}`);
const pfA = (await api('GET', '/api/v1/portfolio', A.token)).body;
const realized = sellPrice * 10n - costA;
check("Alice's realized P&L = proceeds - cost", units(pfA?.realizedPnl) === realized, `${pfA?.realizedPnl} vs ${fmt(realized)}`);
check('Alice holds no shares any more', (pfA?.holdings ?? []).every((h) => h.symbol !== SYMBOL));
const pfB = (await api('GET', '/api/v1/portfolio', B.token)).body;
const hB = (pfB?.holdings ?? []).find((h) => h.symbol === SYMBOL);
check("Bob holds 10 at an average price equal to the trade price", hB?.quantity === 10 && units(hB?.averagePrice) === sellPrice);
check("Bob's unrealized P&L = 10 x last price - cost", hB && units(hB.unrealizedPnl) === units(hB.lastPrice) * 10n - units(hB.costBasis));

section('Real-time updates and isolation');
await sleep(2000);
const bobOrders = new Set([buyB.body.orderId]);
check('Bob received his order updates in real time', wsB?.got.orders.some((m) => bobOrders.has(m.order?.orderId)));
check('Bob received his fill (TAKER) in real time', wsB?.got.trades.some((m) => m.orderId === buyB.body.orderId && m.liquidity === 'TAKER'));
check('Alice received her MAKER fill in real time', wsA?.got.trades.some((m) => m.orderId === sellA.body.orderId && m.liquidity === 'MAKER'));
check('balances were pushed', (wsB?.got.balance.length ?? 0) > 0 && (wsA?.got.balance.length ?? 0) > 0);
check("Alice never received Bob's private order events", !wsA?.got.orders.some((m) => bobOrders.has(m.order?.orderId)));
check("Alice cannot read Bob's order (404, existence hidden)", (await api('GET', `/api/v1/orders/${buyB.body.orderId}`, A.token)).status === 404);
check("Alice cannot cancel Bob's order", (await api('DELETE', `/api/v1/orders/${buyB.body.orderId}`, A.token)).status === 404);
const board = (await api('GET', '/api/v1/leaderboard', A.token)).body;
check('leaderboard exposes only display name, rank, return and trade count',
  (board?.top ?? []).every((e) => Object.keys(e).sort().join() === 'displayName,rank,returnPercent,trades,you'));
wsA?.client.deactivate();
wsB?.client.deactivate();

section('AI Assistant (rule-based)');
const insight = (await api('GET', `/api/v1/assistant/trade-insight?symbol=${encodeURIComponent(SYMBOL)}&side=BUY&type=MARKET&quantity=1`, B.token)).body;
check('pros and cons are returned side by side for a BUY', Array.isArray(insight?.pros) && Array.isArray(insight?.cons)
  && insight.pros.length + insight.cons.length > 0, `${insight?.pros?.length} pros / ${insight?.cons?.length} cons`);
check('pros and cons are based on SIMULATED history and carry the disclaimer',
  insight?.source?.label === 'SIMULATED DATA' && /not 100% accurate/.test(insight?.disclaimer ?? '') && /SIMULATED/.test(insight?.basis ?? ''));
const holdingInsight = (await api('GET', `/api/v1/assistant/trade-insight?symbol=${encodeURIComponent(SYMBOL)}&side=SELL&type=MARKET&quantity=100000`, B.token)).body;
check("a SELL larger than the user's holding is flagged", (holdingInsight?.cons ?? []).some((p) => p.code === 'NOT_ENOUGH_SHARES'));
const kb = (await api('POST', '/api/v1/assistant/ask', B.token, { question: 'What is a limit order?' })).body;
check('a beginner question is answered from the guide', kb?.kind === 'KNOWLEDGE' && kb?.title === 'What is a limit order?');
const pick = (await api('POST', '/api/v1/assistant/ask', B.token, { question: `Should I buy ${SYMBOL}?` })).body;
check('a request for a stock pick gets guidance, not a recommendation', pick?.kind === 'GUIDANCE');
const unknown = (await api('POST', '/api/v1/assistant/ask', B.token, { question: 'who won the cricket match' })).body;
check('an unrelated question gets "I don\'t know", not a guess', unknown?.kind === 'NOT_FOUND');

section('Administration');
if (!env.ADMIN_EMAIL || !env.ADMIN_PASSWORD) {
  check('admin credentials configured (ADMIN_EMAIL / ADMIN_PASSWORD)', false);
} else {
  const adm = await api('POST', '/api/v1/auth/login', null, { email: env.ADMIN_EMAIL, password: env.ADMIN_PASSWORD });
  const T = adm.body?.accessToken;
  check('admin can sign in', adm.status === 200 && adm.body?.user?.role === 'ADMIN');
  check('regular users are refused on admin endpoints', (await api('GET', '/api/v1/admin/system', A.token)).status === 403);
  const sys = (await api('GET', '/api/v1/admin/system', T)).body;
  check('system overview: all components UP', sys?.status === 'UP' && Object.values(sys?.components ?? {}).every((s) => s === 'UP'),
    JSON.stringify(sys?.components));
  const recon = (await api('GET', '/api/v1/admin/ledger/reconciliation', T)).body;
  check('ledger reconciliation is consistent (ledger total 0)', recon?.consistent === true && recon?.ledgerGrandTotal === '0.0000',
    `${recon?.accountsChecked} accounts, ${recon?.problems?.length} problems`);
  const orders = (await api('GET', `/api/v1/admin/orders?symbol=${SYMBOL}&size=50`, T)).body;
  check('admin sees every user\'s orders', (orders?.content ?? []).some((o) => o.orderId === buyB.body.orderId));
  const halt = await api('PATCH', `/api/v1/admin/instruments/${SYMBOL}`, T, { tradingEnabled: false });
  const refused = await order(A.token, { symbol: SYMBOL, side: 'BUY', type: 'LIMIT', quantity: 1, limitPrice: '1.00' });
  await api('PATCH', `/api/v1/admin/instruments/${SYMBOL}`, T, { tradingEnabled: true });
  check('halting trading refuses new orders (409 TRADING_HALTED)', halt.status === 200 && refused.status === 409 && refused.body?.code === 'TRADING_HALTED');
  const C = await register('carol');
  const disable = await api('PATCH', `/api/v1/admin/users/${C.user.id}`, T, { enabled: false });
  const lockedOut = await api('GET', '/api/v1/accounts/me', C.token);
  check('disabling a user blocks their still-valid token immediately', disable.status === 200 && lockedOut.status === 403);
  const audit = (await api('GET', `/api/v1/admin/audit?entityId=${C.user.id}`, T)).body;
  check('the admin action is in the audit log', (audit?.content ?? []).some((a) => a.action === 'USER_DISABLED'));
}

console.log(`\n${passes} passed, ${failures} failed`);
process.exit(failures === 0 ? 0 : 1);
