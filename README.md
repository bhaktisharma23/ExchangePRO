# EXCHANGE PRO

**A distributed stock-exchange and multi-user trading _simulation_ platform.**

Users register, receive ₹1,00,000 of **virtual** money, explore Indian equities, place market/limit orders that are
matched by a custom Java matching engine, and track their portfolio and profit/loss in real time.

> ⚠️ **Simulation only.** EXCHANGE PRO never executes real trades and never handles real money.
> Prices are **synthetic** (labelled `SIMULATED DATA`) unless a licensed, free, redistributable provider is
> configured — none is today. The platform does **not** connect to NSE/BSE.

---

## Project status

| Phase | Scope | Status |
|------:|-------|--------|
| 1 | Project foundation & architecture | ✅ Complete |
| 2 | Authentication, users, virtual accounts | ✅ Complete |
| 3 | Instruments & market-data simulation | ✅ Complete |
| 4 | Custom Java matching engine | ✅ Complete |
| 5 | Trading APIs & double-entry ledger | ✅ Complete |
| 6 | Kafka, Redis, transactional outbox | ✅ Complete |
| 7 | React trading interface | ✅ Complete |
| 8 | Real-time multi-user trading | ✅ Complete |
| 9 | Administration, security, production engineering | ✅ Complete |
| 10 | Final integration, testing, documentation | ⏳ Next |

## What works today

**Phase 9 — administration, security, production engineering** (details: [operations guide](docs/OPERATIONS.md),
[security review](docs/SECURITY_REVIEW.md))

- **Admin dashboard** (`/admin`, ADMIN only): system overview (component health, engine, outbox, WebSocket
  sessions, activity today, JVM), ledger reconciliation, users (search, disable/enable: immediate sign-out
  everywhere), instruments (halt/resume trading), all orders and trades with filters, audit log.
- **Observability:** Prometheus endpoint (HTTP Basic), Prometheus + Grafana in Docker Compose with a provisioned
  dashboard, custom metrics (order latency histogram, outbox, consumers, dead letters, WebSocket, rate limits),
  JSON (ECS) logs with correlation ids.
- **Hardening:** security headers (CSP, frame denial, no-referrer, permissions policy), refresh endpoint
  rate-limited, disabled users blocked immediately, trusted-proxy handling for client IPs, API docs switchable off,
  hourly clean-up of expired sessions and old de-duplication records, index review (V7).
- **Deployment:** Dockerfiles for backend (layered jar, non-root, JRE) and frontend (nginx, security headers, API and
  WebSocket proxy); `docker compose --profile app --profile monitoring up -d --build` runs everything (verified).
- **CI:** GitHub Actions (backend verify, frontend audit/lint/typecheck/test/build, compose validation, image builds).
- **Backups:** `scripts/backup-db.sh` / `restore-db.sh` (verified round trip).
- **Load test:** k6 script; 13,143 requests in 2 min, 0 errors, order placement p95 198 ms on the dev laptop.
- **Not production-ready** (see the security review §10): no TLS, single Kafka broker, `.env` secrets, no MFA,
  single-instance WebSocket broker.

**Phase 8 — real-time, multi-user**

- **Authenticated WebSocket:** the browser sends its access token in the STOMP CONNECT frame; connections
  without a valid token are refused, at most 5 per user, closed when the token expires (the client refreshes
  the token and reconnects automatically, with exponential back-off), heartbeats detect dead connections.
- **Private real-time channels** (only the owner's connections receive them): order status changes, own fills,
  cash balance. Fed by a per-instance Kafka consumer of the Phase 6 events, so pushes work whichever backend
  instance a user is connected to.
- **Public real-time channels:** order book per instrument (coalesced, max 4 per second), anonymous trade tape,
  quotes. Clients can never send messages, and cannot subscribe to anyone else's queues.
- The UI updates the order book, recent trades, open orders, portfolio and balance from pushes (polling drops to
  a 30 s safety net while connected) and toasts when a resting order executes.
- **Leaderboard** (`/leaderboard`): rank by % return on virtual capital; other users see only display name, rank,
  return and trade count, never money, holdings or orders. **Performance statistics** on the Portfolio page.

**Phase 7 — React trading interface** (every screen reads real backend data; prices are SIMULATED)

| Screen | Route | What it does |
|--------|-------|--------------|
| Trading terminal | `/trade/:symbol` | Price and change, candlestick chart with timeframes, order book (click a level to use its price), recent trades, buy/sell ticket, open orders with cancel, funds, holdings, watchlist |
| Market overview | `/markets` | Breadth, movers, all quotes (live), watch stars |
| Instrument explorer | `/instruments` | Search by symbol/company, sector filter, paging |
| Watchlist | `/watchlist` | Saved on the server per user, live quotes |
| Portfolio | `/portfolio` | Equity, cash, invested, unrealized and realized P&L, holdings |
| Orders | `/orders` | Open (cancellable, with confirmation) and completed orders |
| Trade history | `/trades` | Every execution, MAKER/TAKER |
| Account | `/account` | Balances and the account statement (ledger lines) |
| Settings | `/settings` | Display name, order confirmation, default order type, sign out |

- The order ticket validates exactly (lot size, tick size, cash, shares), shows the exact order value using integer
  decimal arithmetic (no floating point), asks for confirmation, and sends a fresh `Idempotency-Key` per order:
  retries after a lost connection reuse it, so an order is never placed twice.
- Toasts for order results, confirmation dialogs, loading skeletons, empty and error states with retry, a
  notifications bell (Phase 6 notifications), and a responsive layout (collapsible menu on small screens).
- Leaderboard (Phase 8) and admin dashboard (Phase 9) are not in the menu yet.

**Phase 6 — Kafka, Redis, transactional outbox**

- Every order, trade and balance change writes versioned events (`OrderPlaced`, `OrderAccepted`,
  `OrderRejected`, `OrderPartiallyFilled`, `OrderFilled`, `OrderCancelled`, `TradeExecuted`, `BalanceUpdated`)
  to an **outbox table in the same database transaction**; a relay publishes them to Kafka in order
  (at-least-once, retried with exponential back-off). Simulated prices go to a log-compacted
  `MarketPriceUpdated` topic.
- **Idempotent consumers:** user notifications (de-duplicated by event id in the same transaction) and the
  Redis latest-price cache (keeps only the newest price). Failing messages are retried, then moved to a
  `<topic>.DLT` dead-letter topic; poison messages (bad JSON, unknown version) go there immediately.
- **Redis:** shared token-bucket rate limits (orders per user, login/registration per IP, `429` + `Retry-After`),
  cached instrument master data, latest prices. If Redis is down, requests still work (fail open).
- **Monitoring:** `/actuator/health` shows `kafka`, `redis` and `outbox` (backlog); custom metrics at
  `/actuator/metrics` (ADMIN only).
- `docker compose up -d` runs PostgreSQL, Kafka (KRaft) and Redis; integration tests use the same images via
  Testcontainers.

**Phase 5 — trading APIs, double-entry ledger, portfolio** (backend APIs; the trading screens are Phase 7)

- Place MARKET/LIMIT orders, cancel, order status, order history and trade history over REST, for the
  signed-in user only. Every placement needs an `Idempotency-Key`: a retry never places a second order.
- One database transaction per order, run on the instrument's engine thread: lock accounts (in id order, so no
  deadlocks) → reserve cash (BUY) or shares (SELL) → match → settle every trade → release leftovers → commit.
  If anything fails, everything rolls back and the in-memory book is rebuilt from the database.
- **Double-entry ledger** (`CASH_AVAILABLE`, `CASH_RESERVED`, `SYSTEM_FUNDING`): every movement is a balanced,
  append-only set of entries; a database trigger refuses any transaction that does not sum to zero.
- Positions with exact cost basis, average purchase price, realized and unrealized P&L (at the latest
  **SIMULATED** price). No short selling, no overselling, no negative balances (checked in Java and by database
  constraints).
- Open orders survive restarts (books rebuilt from the database with their original time priority).
- Append-only audit log; admin reconciliation report proving balances = ledger = open orders.
- **SIMULATED LIQUIDITY**: a system market-maker account quotes 2 bids and 2 asks around every simulated price,
  through the same rules, reservations and ledger as users, so users can trade immediately.

**Phase 4 — custom matching engine** (backend only; order APIs and the ledger connect to it in Phase 5)

- Limit order book per instrument: bids by highest price, asks by lowest, FIFO within a price; O(1) cancel.
- Price-time priority matching for MARKET and LIMIT, BUY and SELL; partial and full fills; trades at the resting
  order's price; market-order remainders cancelled; owner-checked cancellation; explicit reject reasons.
- Single-writer concurrency: each instrument is owned by one partition thread; instruments run in parallel;
  bounded queues give back-pressure.
- Verified by rule tests, differential fuzzing against a reference engine (150 000 random operations), and
  multi-threaded tests. Benchmark: ~190 000 orders/s on one instrument (p50 ≈ 2.6 µs), ~370 000 orders/s across
  8 instruments on this development laptop.


**Phase 3 — instruments and simulated market data**

- 43 NSE-listed large-cap equities (symbol, name, sector, ₹0.05 tick, lot size 1) with search and details.
- Deterministic price simulator (mean-reverting geometric Brownian motion, seeded per instrument) producing
  last price, bid/ask, sizes, day open/high/low, previous close, change and volume — every price labelled
  **SIMULATED DATA** with its timestamp.
- One year of daily and 24 hours of 1-minute history generated on first start; candles for 1m, 5m, 15m, 1h and 1d
  (IST-aligned), with the still-forming candle merged in live.
- Live quotes over WebSocket/STOMP (`/topic/market/quotes`, one batch per second).
- Frontend: Markets page (breadth, top gainers/losers/most active, live quote table) and instrument page with a
  candlestick + volume chart (TradingView Lightweight Charts), timeframe selector and quote details.


**Phase 2 — authentication and virtual accounts**

- Registration, login, logout; passwords hashed with BCrypt (cost 12).
- Short-lived JWT access tokens (15 min) + opaque refresh tokens in an `HttpOnly; Secure; SameSite=Strict` cookie,
  rotated on every use, stored only as SHA-256 hashes, with reuse detection (a replayed token revokes the session).
- Roles `USER` and `ADMIN`; deny-by-default security; optional bootstrap admin from environment variables.
- Every new user gets a virtual trading account with **₹1,00,000.00**, created atomically with the user.
- Users can only ever read their own profile and account (the user id comes from the token, never from the URL).
- Frontend: login, registration, account/profile page, protected routes, silent session restore and refresh.

**Phase 1 — foundation**


- Spring Boot 3.5 backend (Java 21) with a modular-monolith package layout.
- PostgreSQL 16 with Flyway migrations (`V1__baseline`).
- `GET /api/v1/system/status` — version, live database/migration state, active market-data mode.
- Actuator health, liveness and readiness probes; OpenAPI/Swagger UI.
- Consistent RFC 9457 Problem Details error responses with machine-readable `code`.
- Correlation ID on every request (`X-Correlation-Id` header + every log line).
- All configuration via environment variables; no secrets in source.
- React 19 + TypeScript + Vite + Tailwind CSS frontend with a live **System status** screen.
- Backend unit tests, a full-stack integration test against a real PostgreSQL 16, and frontend component tests.

## Tech stack

| Layer | Technologies |
|-------|--------------|
| Backend | Java 21, Spring Boot 3.5, Maven, Spring Web MVC, Bean Validation, Spring Data JPA/Hibernate, Actuator, Springdoc OpenAPI |
| Database | PostgreSQL 16, Flyway |
| Frontend | React 19, TypeScript 5.9, Vite 8, Tailwind CSS 4, React Router 7, TanStack Query 5, Lucide icons |
| Messaging & cache | Apache Kafka 3.9 (KRaft), Spring Kafka, Redis 7.4 (Lettuce), Spring Cache |
| Testing | JUnit 5, Mockito, AssertJ, MockMvc, Zonky embedded PostgreSQL, Testcontainers (Kafka, Redis), Awaitility, Vitest, Testing Library |
| Infrastructure | Docker Compose |
| _Planned_ | Prometheus + Grafana, GitHub Actions, k6 (P9) |

## Repository layout

```
ExchangePRO/
├── backend/                  Spring Boot application (Maven, Java 21)
│   ├── src/main/java/com/exchangepro/
│   │   ├── auth user account instrument marketdata trading matching orderbook
│   │   ├── portfolio ledger trade notification leaderboard admin   ← feature modules
│   │   ├── common            error model, web filters (shared by all modules)
│   │   ├── config            CORS, OpenAPI, typed properties, clock
│   │   ├── infrastructure    Kafka/Redis/outbox adapters (Phase 6)
│   │   └── system            system status endpoint
│   ├── src/main/resources/
│   │   ├── application.yml
│   │   └── db/migration/     Flyway SQL migrations (V1__baseline.sql, ...)
│   └── src/test/             unit tests (*Test) and integration tests (*IT)
├── frontend/                 React + Vite application
│   └── src/  components pages layouts hooks services stores types utils charts styles test
├── docs/ARCHITECTURE.md      architecture and design decisions
├── docker-compose.yml        local PostgreSQL, Kafka, Redis
└── .env.example              environment variable template
```

## Prerequisites

All free:

| Tool | Version | Notes |
|------|---------|-------|
| JDK | 21 | `java -version` |
| Node.js | 24.x (≥ 22.13) | `node -v` |
| Docker Desktop | any recent | Free for personal/education use. Runs PostgreSQL, Kafka and Redis, and the integration tests. Needs WSL 2 on Windows. |

Maven does **not** need to be installed: use the bundled wrapper (`./mvnw` / `mvnw.cmd`).

## Quick start

```bash
# 1. Configure environment (then edit the passwords in .env)
cp .env.example .env

# 2. Start PostgreSQL, Kafka and Redis
docker compose up -d
docker compose ps            # wait until all three are "healthy"

# 3. Start the backend  (http://localhost:8080)
cd backend
./mvnw spring-boot:run       # Windows: mvnw.cmd spring-boot:run

# 4. Start the frontend (http://localhost:5173), in a second terminal
cd frontend
npm install
npm run dev
```

Open <http://localhost:5173> — the **System status** page shows backend, database and market-data state.
The first start on an empty database generates a year of simulated price history, which can take several
minutes on a slow machine; later starts reuse it.
The Vite dev server proxies `/api` and `/actuator` to the backend, so no CORS setup is needed in development.

### Useful URLs

| URL | Purpose |
|-----|---------|
| http://localhost:5173 | Frontend |
| http://localhost:8080/api/v1/system/status | System status JSON (public) |
| http://localhost:8080/actuator/health | Health (incl. database) |
| http://localhost:8080/actuator/health/liveness · `/readiness` | Container probes |
| http://localhost:8080/swagger-ui.html | Interactive API docs |
| http://localhost:8080/v3/api-docs | OpenAPI 3 spec |

## API (Phase 2)

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| POST | `/api/v1/auth/register` | public | Create user + virtual account, sign in |
| POST | `/api/v1/auth/login` | public | Sign in |
| POST | `/api/v1/auth/refresh` | refresh cookie | Rotate refresh token, new access token |
| POST | `/api/v1/auth/logout` | refresh cookie | Revoke session, clear cookie |
| GET / PATCH | `/api/v1/users/me` | USER/ADMIN | Own profile / change display name |
| GET | `/api/v1/accounts/me` | USER | Own virtual balances |
| GET | `/api/v1/admin/users` | ADMIN | Paginated user list |
| GET | `/api/v1/system/status` | public | System status |

### Phase 5 endpoints

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| POST | `/api/v1/orders` (header `Idempotency-Key`) | USER | Place an order → `201` (`200` + `Idempotent-Replayed: true` on retry) |
| DELETE | `/api/v1/orders/{id}` | USER | Cancel an open order; releases reserved cash/shares |
| GET | `/api/v1/orders/{id}` | USER | Order status |
| GET | `/api/v1/orders?symbol=&status=OPEN,PARTIALLY_FILLED&page=&size=` | USER | Order history |
| GET | `/api/v1/trades?symbol=&orderId=&page=&size=` | USER | Own executions (side, price, value, MAKER/TAKER) |
| GET | `/api/v1/portfolio` | USER | Cash, holdings, average price, realized/unrealized P&L |
| GET | `/api/v1/accounts/me/ledger` | USER | Account statement (ledger lines) |
| GET | `/api/v1/admin/ledger/reconciliation` | ADMIN | Proves balances, ledger, orders and positions agree |
| GET | `/api/v1/admin/audit?accountId=&entityId=` | ADMIN | Audit log |

Example:

```bash
curl -X POST http://localhost:8080/api/v1/orders   -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json"   -H "Idempotency-Key: $(uuidgen)"   -d '{"symbol":"INFY","side":"BUY","type":"LIMIT","quantity":10,"limitPrice":"1500.05"}'
```

Rejections that depend on the account (`INSUFFICIENT_FUNDS`, `INSUFFICIENT_SHARES`, `NO_LIQUIDITY`) return
`201` with `status: REJECTED` and a `rejectReason`; invalid input returns `422 INVALID_ORDER` with a `reason`.

### Phase 9: administration and operations

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| GET | `/api/v1/admin/system` | ADMIN | Health, engine, outbox, sessions, activity, runtime |
| GET | `/api/v1/admin/users?query=` | ADMIN | Search users |
| PATCH | `/api/v1/admin/users/{id}` `{"enabled": false}` | ADMIN | Disable / enable (audited) |
| GET / PATCH | `/api/v1/admin/instruments[/{symbol}]` `{"tradingEnabled": false}` | ADMIN | Halt / resume trading (audited) |
| GET | `/api/v1/admin/orders?symbol=&status=&trader=` | ADMIN | All orders |
| GET | `/api/v1/admin/trades?symbol=` | ADMIN | All trades with buyer and seller |
| GET | `/actuator/prometheus` | Basic `prometheus:${PROMETHEUS_SCRAPE_PASSWORD}` | Metrics for Prometheus |

### Phase 8: real-time and ranking

| Kind | Destination / path | Who | Content |
|------|--------------------|-----|---------|
| WS | `/ws` + STOMP `CONNECT` with `Authorization: Bearer <token>` | signed-in users | the only way in |
| WS | `/topic/market/quotes` | any user | quote batches |
| WS | `/topic/market/orderbook/{symbol}` | any user | aggregated book snapshots |
| WS | `/topic/market/trades/{symbol}` | any user | anonymous executions |
| WS | `/user/queue/orders`, `/user/queue/trades`, `/user/queue/balance` | the owner only | own order updates, fills, cash |
| GET | `/api/v1/leaderboard` | USER/ADMIN | top 50 + own rank (public fields only) |
| GET | `/api/v1/portfolio/performance` | USER | own statistics |

### Phase 7 endpoints

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| GET | `/api/v1/market/orderbook/{symbol}?depth=1..50` | USER/ADMIN | Aggregated price levels (no owners) |
| GET | `/api/v1/market/trades/{symbol}?limit=1..100` | USER/ADMIN | Latest executions, anonymous |
| GET | `/api/v1/watchlist` | USER/ADMIN | Own watchlist |
| PUT / DELETE | `/api/v1/watchlist/{symbol}` | USER/ADMIN | Add (idempotent, max 50) / remove |

### Phase 6 endpoints

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| GET | `/api/v1/notifications?unreadOnly=&page=&size=` | USER | Own notifications (from Kafka order events) |
| GET | `/api/v1/notifications/unread-count` | USER | Unread count |
| POST | `/api/v1/notifications/{id}/read` | USER | Mark as read |
| GET | `/actuator/health` | public | Includes `kafka`, `redis`, `outbox` |
| GET | `/actuator/metrics/{name}` | ADMIN | e.g. `exchangepro.outbox.pending`, `exchangepro.events.dead.lettered` |

Rate-limited requests return `429` with `Retry-After`; every limited endpoint sends `RateLimit-Limit` and
`RateLimit-Remaining` headers.

### Phase 3 endpoints

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| GET | `/api/v1/instruments?query=&sector=&page=&size=` | USER/ADMIN | Search by symbol or company name |
| GET | `/api/v1/instruments/sectors` | USER/ADMIN | Sectors |
| GET | `/api/v1/instruments/{symbol}` | USER/ADMIN | Instrument master data |
| GET | `/api/v1/market/overview` | USER/ADMIN | All quotes, movers, breadth |
| GET | `/api/v1/market/quotes/{symbol}` | USER/ADMIN | One quote |
| GET | `/api/v1/market/candles/{symbol}?timeframe=1m\|5m\|15m\|1h\|1d&limit=1..1000` | USER/ADMIN | OHLCV candles |
| WS | `/ws` → STOMP `SUBSCRIBE /topic/market/quotes` | public (read-only) | Live quote batches (`type: QUOTES, version: 1`) |

Full, interactive documentation: <http://localhost:8080/swagger-ui.html> (click **Authorize** and paste an access token).

## Environment variables

Defined in [`.env.example`](.env.example). The backend reads them from the real environment first, then from the
repository-root `.env` file. Docker Compose reads `.env` automatically.

| Variable | Default | Used by | Description |
|----------|---------|---------|-------------|
| `POSTGRES_DB` | `exchangepro` | Compose | Database name created in the container |
| `POSTGRES_USER` | `exchangepro` | Compose | Database owner role |
| `POSTGRES_PASSWORD` | _(required)_ | Compose | Database password |
| `POSTGRES_PORT` | `5432` | Compose | Host port mapped to PostgreSQL |
| `DB_URL` | `jdbc:postgresql://localhost:5432/exchangepro` | Backend | JDBC URL |
| `DB_USERNAME` | `exchangepro` | Backend | Database user |
| `DB_PASSWORD` | _(required)_ | Backend | Database password |
| `DB_POOL_MAX_SIZE` | `10` | Backend | HikariCP maximum pool size |
| `SERVER_PORT` | `8080` | Backend | HTTP port |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:5173` | Backend | Comma-separated allowed browser origins |
| `HEALTH_SHOW_DETAILS` | `never` | Backend | Actuator health details: `never` / `when-authorized` / `always` |
| `LOG_LEVEL_APP` | `INFO` | Backend | Log level for `com.exchangepro.*` |
| `JWT_SECRET` | _(required)_ | Backend | HMAC key for access tokens, ≥ 32 characters. Generate: `node -e "console.log(require('crypto').randomBytes(48).toString('base64'))"` |
| `JWT_ACCESS_TOKEN_TTL` | `PT15M` | Backend | Access-token lifetime (ISO-8601 duration) |
| `REFRESH_TOKEN_TTL` | `P7D` | Backend | Refresh-token / session lifetime |
| `REFRESH_COOKIE_SECURE` | `true` | Backend | `Secure` flag on the refresh cookie (browsers allow it on http://localhost) |
| `ADMIN_EMAIL` / `ADMIN_PASSWORD` | _(empty)_ | Backend | Optional: creates this ADMIN user at startup if it does not exist |
| `MARKET_SIMULATION_ENABLED` | `true` | Backend | Run the price simulator's ticker |
| `MARKET_SIMULATION_TICK_INTERVAL` | `PT1S` | Backend | Time between price updates |
| `MARKET_SIMULATION_TIME_SCALE` | `2` | Backend | Simulation speed (1 = realistic volatility per real second) |
| `MARKET_SIMULATION_SEED` | `20260101` | Backend | Random seed; same seed ⇒ same price paths |
| `MATCHING_PARTITIONS` | `4` | Backend | Matching-engine worker threads (each instrument always uses the same one) |
| `MARKET_MAKER_ENABLED` | `true` | Backend | Run the SIMULATED liquidity provider |
| `MARKET_MAKER_REFRESH_INTERVAL` | `PT15S` | Backend | How often it checks and refreshes its quotes |
| `KAFKA_PORT` | `9092` | Compose | Host port of Kafka |
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | Backend | Kafka brokers |
| `KAFKA_TOPIC_PARTITIONS` | `3` | Backend | Partitions per topic (created at startup) |
| `REDIS_HOST` / `REDIS_PORT` | `localhost` / `6379` | Backend / Compose | Redis address |
| `REDIS_PASSWORD` | _(required for Compose)_ | Compose + Backend | Redis password |
| `RATE_LIMIT_ENABLED` | `true` | Backend | Turn rate limiting off (e.g. load tests) |
| `OUTBOX_RELAY_ENABLED` | `true` | Backend | Publish outbox events to Kafka |
| `JWT_SECRET` (Compose) | _(required for `--profile app`)_ | Compose | Passed to the backend container |
| `BACKEND_PORT` / `FRONTEND_PORT` | `8180` / `8088` | Compose | Host ports of the containerized app |
| `API_DOCS_ENABLED` | `true` (`false` in Compose) | Backend | Swagger UI and `/v3/api-docs` |
| `FORWARD_HEADERS_STRATEGY` | `none` (`native` in Compose) | Backend | Trust `X-Forwarded-For` from private-network proxies |
| `PROMETHEUS_SCRAPE_PASSWORD` | _(empty = disabled)_ | Backend + Prometheus | Basic-auth password of `/actuator/prometheus` |
| `GRAFANA_ADMIN_PASSWORD` | _(required for `--profile monitoring`)_ | Grafana | Grafana `admin` password |
| `SPRING_PROFILES_ACTIVE=json-logs` | _(off)_ | Backend | JSON (ECS) log lines |
| `MARKET_DATA_MODE` | `SIMULATION` | Backend | `SIMULATION` only; `REAL` is refused at startup until a licensed provider exists |
| `VITE_DEV_BACKEND_URL` | `http://localhost:8080` | Frontend (dev) | Target of the Vite dev proxy |
| `VITE_API_BASE_URL` | _(empty = same origin)_ | Frontend | Absolute API base URL for production builds |

## Testing

### Backend

```bash
cd backend
./mvnw test       # unit + web-slice tests (*Test) — fast, no database
./mvnw verify     # also runs integration tests (*IT) against a real PostgreSQL 16
```

Integration tests use **Zonky embedded PostgreSQL** (real PostgreSQL 16 binaries, in-process) and
**Testcontainers** for real Kafka and Redis, so **Docker Desktop must be running** for `./mvnw verify`.
The containers are started once and shared by all integration-test classes.

### Matching-engine benchmark (optional, ~30 s)

```bash
cd backend
./mvnw test -Dtest=MatchingEngineBenchmark -Dsurefire.excludedGroups=
```

### Frontend

```bash
cd frontend
npm run typecheck   # TypeScript, strict mode
npm run lint        # ESLint
npm test            # Vitest + Testing Library
npm run build       # production build into dist/
```

> **Windows + Git Bash note:** if Vitest reports `failed to find the current suite`, you entered the folder with a
> lower-case drive letter (`cd /c/...` → `c:\`). Use `cd "C:/ExchangePRO/frontend"` or run the tests from
> PowerShell, CMD or your IDE. It is a Vitest module-resolution quirk, not a test failure.

## Market data policy

The development budget is ₹0, and market data is licensed. Therefore:

1. **SIMULATION mode** (default, fully functional from Phase 3): prices, OHLC candles, volume and bid/ask are
   generated by the platform. Every price display carries the `SIMULATED DATA` label. Generated prices are never
   presented as genuine exchange prices.
2. **REAL mode** is a pluggable provider interface. It will only be enabled for a free source whose terms
   explicitly allow multi-user display/redistribution, with attribution, source and last-updated timestamp shown.
   No such provider is integrated; the backend **refuses to start** with `MARKET_DATA_MODE=REAL`.
3. No scraping of NSE/BSE websites, no paid APIs, no redistribution of personal API access.

## Known limitations

- No self-trade prevention: a user's own BUY can match their own SELL (settled correctly, shown as two fills).
- No trading fees, taxes or brokerage; orders are day-less (good till cancelled); no circuit limits or
  trading sessions.
- A MARKET BUY reserves exactly the cost of the liquidity in the book at that moment; if the account cannot
  afford all of it, the whole order is rejected (no "buy what I can afford").
- The market maker's share inventory is issued from nothing at its creation (audited as `SHARES_ISSUED`);
  shares are not part of the double-entry cash ledger (positions and trades are their record).
- Each order is processed in a database transaction on its engine thread, so throughput is bounded by
  PostgreSQL, far below the in-memory engine benchmark. End-to-end throughput has not been measured yet
  (load testing is Phase 9).
- The market maker creates new order rows when it re-quotes (only when a quote drifts > 0.10 %); no clean-up of
  old finished orders yet.

- The simulated market trades continuously (24×7, no NSE sessions or holidays); days are IST calendar days.
- If the backend is stopped, the simulator resumes from the last stored price; the stopped period has no candles.
- Quote bid/ask come from the simulator; the order book is real and is fed by the market maker and users.
- The in-memory broker of Spring (simple broker) serves WebSocket clients of ONE instance. Private pushes work
  across instances (Kafka), but order-book pushes come from the instance that runs the matching engine. A
  multi-instance deployment would need an external STOMP broker relay (e.g. RabbitMQ).
- Pushes are best effort (no replay of missed messages); on reconnect the screens re-read state over REST.
- Leaderboard returns are recomputed every 30 s; display names are visible to other users on it.
- Order and preference settings ("confirm orders", default order type) are stored per browser, not per account.

- Login rate limiting is per IP only (no per-account lockout). Behind a reverse proxy set
  `FORWARD_HEADERS_STRATEGY=native` (the Compose deployment does).
- `processed_events` rows are purged after 30 days; the market maker's finished orders are never archived.
- Event delivery is at-least-once, not exactly-once: consumers are idempotent instead. Only one outbox relay
  should run per database to keep strict publication order (a second one is safe but may reorder events).
- Kafka runs as a single broker with replication factor 1 (development setup); Redis has no persistence
  (it only holds caches and counters).
- There is no password-change or password-reset flow (no e-mail service on a ₹0 budget).
- The GitHub Actions workflow is validated locally (actionlint) but has not run on GitHub before your first push.

## License

Educational project. Not affiliated with NSE, BSE or any broker.
