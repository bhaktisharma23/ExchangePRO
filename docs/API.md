# EXCHANGE PRO — API reference

- **Machine-readable spec:** [`openapi.json`](openapi.json) (OpenAPI 3.1, exported from the running backend in
  Phase 10, refreshed with the assistant; 43 operations). Interactive: `http://localhost:8080/swagger-ui.html` when `API_DOCS_ENABLED=true`
  (default in development, off in the Docker deployment). Click **Authorize** and paste an access token.
- **Base path:** `/api/v1`. JSON everywhere. **Money and prices are decimal strings** (`"1500.0500"`), never JSON
  numbers. Times are ISO-8601 UTC.
- **Authentication:** `Authorization: Bearer <accessToken>` (15 minutes). The refresh token is an HttpOnly cookie
  set by register/login and used only by `/auth/refresh`.
- **Errors:** RFC 9457 Problem Details with a stable `code`, `detail`, `correlationId`, `timestamp`; validation
  errors add `errors: [{field, message}]`; invalid orders add `reason`.

```json
{ "status": 422, "code": "INVALID_ORDER", "reason": "PRICE_NOT_ON_TICK",
  "detail": "Limit price must be a multiple of the tick size 0.05", "correlationId": "…", "timestamp": "…" }
```

| HTTP | Codes |
|------|-------|
| 400 | `VALIDATION_FAILED`, `MALFORMED_REQUEST` |
| 401 | `UNAUTHORIZED`, `INVALID_CREDENTIALS`, `INVALID_REFRESH_TOKEN` |
| 403 | `FORBIDDEN`, `ACCOUNT_DISABLED` |
| 404 | `RESOURCE_NOT_FOUND` (also for other users' orders: existence is not revealed) |
| 409 | `EMAIL_ALREADY_REGISTERED`, `ORDER_NOT_CANCELLABLE`, `TRADING_HALTED`, `CONFLICT` |
| 422 | `INVALID_ORDER` (+`reason`), `IDEMPOTENCY_KEY_REUSED`, `BUSINESS_RULE_VIOLATION` |
| 429 | `RATE_LIMITED` (+ `Retry-After`) |
| 503 | `TRADING_BUSY`, `TRADING_UNAVAILABLE`, `MARKET_DATA_UNAVAILABLE` |

## Authentication and profile

| Method | Path | Auth | Notes |
|--------|------|------|-------|
| POST | `/auth/register` `{email, password, displayName}` | public, rate-limited per IP | creates user + account with ₹1,00,000; `201` with `{accessToken, tokenType, expiresIn, user}` and the refresh cookie |
| POST | `/auth/login` `{email, password}` | public, rate-limited per IP | |
| POST | `/auth/refresh` | refresh cookie, rate-limited per IP | rotates the cookie; reuse of an old cookie signs the session out |
| POST | `/auth/logout` | refresh cookie | `204`, idempotent |
| GET / PATCH | `/users/me` `{displayName}` | user | own profile |

## Account, portfolio, ranking

| Method | Path | Notes |
|--------|------|-------|
| GET | `/accounts/me` | `{availableBalance, reservedBalance, totalBalance}` |
| GET | `/accounts/me/ledger?page&size` | account statement (double-entry lines) |
| GET | `/portfolio` | cash, holdings (avg price, cost basis, last price, unrealized and realized P&L), `priceSource` |
| GET | `/portfolio/performance` | own statistics: return, trades, fill rate, turnover, rank |
| GET | `/leaderboard` | top 50 + own row; public fields only (name, rank, % return, trades) |
| GET / PUT / DELETE | `/watchlist`, `/watchlist/{symbol}` | PUT is idempotent; max 50 |
| GET | `/notifications?unreadOnly&page&size`, `/notifications/unread-count` | from Kafka order events |
| POST | `/notifications/{id}/read` | |

## Market data (all prices SIMULATED)

| Method | Path | Notes |
|--------|------|-------|
| GET | `/instruments?query&sector&page&size`, `/instruments/sectors`, `/instruments/{symbol}` | 43 NSE equities |
| GET | `/market/overview` | all quotes, movers, breadth, `source` |
| GET | `/market/quotes/{symbol}` | |
| GET | `/market/candles/{symbol}?timeframe=1m\|5m\|15m\|1h\|1d&limit=1..1000` | OHLCV |
| GET | `/market/orderbook/{symbol}?depth=1..50` | aggregated levels `{price, quantity, orders}`, `sequence` |
| GET | `/market/trades/{symbol}?limit=1..100` | anonymous executions |
| GET | `/system/status` | public: version, database, schema version, market-data mode |

## Orders and trades

| Method | Path | Notes |
|--------|------|-------|
| POST | `/orders` + header `Idempotency-Key` (8–64 chars) | `{symbol, side: BUY\|SELL, type: LIMIT\|MARKET, quantity, limitPrice?}` → `201` order; retry with the same key → `200` + `Idempotent-Replayed: true`; account-dependent rejections are `201` with `status: REJECTED` and `rejectReason` (`INSUFFICIENT_FUNDS`, `INSUFFICIENT_SHARES`, `NO_LIQUIDITY`) |
| GET | `/orders/{id}` | status, filled/open/cancelled quantity, average price, reserved amount |
| GET | `/orders?symbol&status=OPEN,PARTIALLY_FILLED&page&size` | history, newest first |
| DELETE | `/orders/{id}` | cancel; releases reserved cash/shares; cancelling twice is harmless; `409` if filled/rejected |
| GET | `/trades?symbol&orderId&page&size` | own executions with side, value, MAKER/TAKER |

Example:

```bash
curl -X POST http://localhost:8080/api/v1/orders \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" -H "Idempotency-Key: $(uuidgen)" \
  -d '{"symbol":"INFY","side":"BUY","type":"LIMIT","quantity":10,"limitPrice":"1500.05"}'
```

## Assistant (beginner's guide; rule-based, no language model)

| Method | Path | Notes |
|--------|------|-------|
| GET | `/assistant/trade-insight?symbol&side=BUY\|SELL&type=LIMIT\|MARKET&quantity&limitPrice?` | `{price, orderValue, pros[], cons[], statistics, basis, source, disclaimer}`; each point `{code, title, detail}`; calculated from SIMULATED price history, the order book and the caller's own account (administrators: market points only) |
| POST | `/assistant/ask` `{question}` or `{topicId}` | `{kind: KNOWLEDGE\|MARKET_DATA\|GUIDANCE\|NOT_FOUND, title, answer, related[], symbol?, source?, disclaimer}`; question at most 500 characters; requests for predictions or picks get `GUIDANCE`, never a recommendation |
| GET | `/assistant/topics` | starter topics and all topics of the guide |

## Administration (role ADMIN)

| Method | Path | Notes |
|--------|------|-------|
| GET | `/admin/system` | component health, engine, outbox, WebSocket sessions, activity today, runtime |
| GET | `/admin/ledger/reconciliation` | proves balances = ledger = open orders = positions |
| GET | `/admin/users?query&page&size` | search |
| PATCH | `/admin/users/{id}` `{enabled}` | disable = immediate sign-out everywhere (audited) |
| GET / PATCH | `/admin/instruments`, `/admin/instruments/{symbol}` `{tradingEnabled}` | halt/resume (audited) |
| GET | `/admin/orders?symbol&status&trader&page&size`, `/admin/trades?symbol&page&size` | all users |
| GET | `/admin/audit?accountId&entityId&page&size` | audit log |

## Real time (WebSocket + STOMP)

Endpoint `/ws`. Send `CONNECT` with header `Authorization: Bearer <accessToken>`; connections without a valid token
are refused, at most 5 per user, closed when the token expires (close code 4001; reconnect with a new token).
Clients can only SUBSCRIBE; SEND is refused. Every message has `type` and `version`.

| Destination | Who | Message |
|-------------|-----|---------|
| `/topic/market/quotes` | any user | `QUOTES`: all quotes, once per second |
| `/topic/market/orderbook/{symbol}` | any user | `ORDER_BOOK`: top 10 levels per side, at most 4/s |
| `/topic/market/trades/{symbol}` | any user | `TRADE`: anonymous execution |
| `/user/queue/orders` | owner only | `ORDER`: `OrderPlaced`, `OrderAccepted`, `OrderPartiallyFilled`, `OrderFilled`, `OrderCancelled`, `OrderRejected` |
| `/user/queue/trades` | owner only | `FILL`: own execution with MAKER/TAKER |
| `/user/queue/balance` | owner only | `BALANCE`: available, reserved, total |

## Operations

| Path | Auth | Notes |
|------|------|-------|
| `/actuator/health`, `/health/liveness`, `/health/readiness` | public | details only when `HEALTH_SHOW_DETAILS` allows |
| `/actuator/info` | public | |
| `/actuator/metrics/{name}` | ADMIN | |
| `/actuator/prometheus` | HTTP Basic `prometheus` / `PROMETHEUS_SCRAPE_PASSWORD` | refused when unset |

Kafka topics (internal): `exchangepro.orders`, `exchangepro.trades`, `exchangepro.balances`,
`exchangepro.market-prices` (compacted), each with a `.DLT` dead-letter topic. Envelope:
`{eventId, eventType, eventVersion, occurredAt, aggregateType, aggregateId, correlationId, payload}`.
