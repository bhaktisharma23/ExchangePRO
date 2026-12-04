# EXCHANGE PRO — Architecture

This document explains **how the system is structured and why**. Sections 3-9 were written as each phase was
built (the phase is named in the heading); section 1 shows the final system. For a narrative tour see
[WALKTHROUGH.md](WALKTHROUGH.md); the schema is in [DATABASE.md](DATABASE.md) and the API in [API.md](API.md).

## 1. High-level view

```mermaid
flowchart TB
    subgraph Client
        SPA["React SPA (TypeScript, Vite)<br/>TanStack Query - Zustand - STOMP client"]
    end
    subgraph Edge["frontend container"]
        NG["nginx<br/>static files - /api, /ws, /actuator proxy<br/>security headers"]
    end
    subgraph Backend["backend container: Spring Boot modular monolith"]
        direction TB
        API["REST controllers<br/>auth - account - portfolio - orders - market - admin"]
        WS["STOMP WebSocket broker<br/>JWT on CONNECT - user queues"]
        TS["TradingService<br/>validation - idempotency - halts"]
        ME["Matching engine<br/>1 writer thread per partition (4)<br/>price-time priority"]
        OP["OrderProcessor<br/>one DB transaction per order:<br/>reserve - match - settle - ledger - outbox - audit"]
        SIM["Price simulator<br/>SIMULATED DATA, 43 instruments"]
        MM["Market maker<br/>SIMULATED LIQUIDITY"]
        OR["Outbox relay"]
        CONS["Kafka consumers<br/>notifications - real-time relay - prices to Redis"]
        LB["Leaderboard / maintenance jobs"]
    end
    PG[("PostgreSQL 16<br/>source of truth<br/>Flyway V1-V7, ledger triggers")]
    KF[["Kafka (KRaft)<br/>orders - trades - balances - market-prices + DLT"]]
    RD[("Redis<br/>rate limits - instrument cache<br/>latest prices - disabled users")]
    PROM["Prometheus"] --> GRAF["Grafana"]

    SPA -- "HTTPS JSON" --> NG
    SPA -- "WebSocket" --> NG
    NG --> API
    NG --> WS
    API --> TS --> ME --> OP --> PG
    MM --> TS
    SIM --> WS
    SIM --> KF
    OR -- "reads committed events" --> PG
    OR --> KF
    KF --> CONS
    CONS --> WS
    CONS --> PG
    CONS --> RD
    API --> RD
    LB --> PG
    PROM -- "/actuator/prometheus (Basic auth)" --> API
```

**Reading the diagram**

- **One deployable backend** with module packages (`auth`, `user`, `account`, `instrument`, `marketdata`,
  `matching`, `orderbook`, `trading`, `trade`, `portfolio`, `ledger`, `audit`, `events`, `infrastructure`,
  `notification`, `realtime`, `leaderboard`, `marketmaker`, `watchlist`, `admin`, `system`, `common`, `config`).
- **Synchronous path (money):** HTTP -> `TradingService` -> the instrument's engine thread -> `OrderProcessor`,
  which does everything in one PostgreSQL transaction. Nothing financial depends on Kafka or Redis.
- **Asynchronous path (telling people):** committed outbox rows -> Kafka -> idempotent consumers -> WebSocket
  pushes, notifications and the Redis price cache. If Kafka is down, trading continues and events wait in the
  outbox.
- **Redis is optional for correctness:** rate limiting fails open, caches fall back to PostgreSQL.
- **Deployment:** `docker-compose.yml` runs postgres, redis and kafka by default, plus the backend and nginx
  frontend with `--profile app`, and Prometheus and Grafana with `--profile monitoring`
  ([OPERATIONS.md](OPERATIONS.md)).

## 2. Why a modular monolith?

A **monolith** is one deployable application. A **modular** monolith keeps strict internal boundaries between
feature modules, as if they were separate services, while still sharing one process and one database.

- **Simpler to build, test and debug** than microservices: one `mvn verify`, one process, local transactions.
- **Financial consistency is easier**: placing an order and reserving funds can share one ACID database
  transaction. Across microservices this needs sagas or distributed transactions.
- **Still extractable**: because each module talks to others only through its public services, DTOs and events
  (Kafka from Phase 6), a module such as `matching` can later become its own service.

### Module rules

1. Each top-level package under `com.exchangepro` is a module with a `package-info.java` describing it.
2. `common` and `config` must not depend on any feature module.
3. Modules call each other through **service interfaces and DTOs**, never another module's repositories or JPA
   entities.
4. Controllers are thin: they validate input, call one service method and map the result to a DTO.
5. JPA entities never leave the service layer (`spring.jpa.open-in-view=false` enforces this at runtime).

## 3. Backend building blocks (Phase 1)

| Concern | Class / file | How it works |
|---------|--------------|--------------|
| Typed configuration | `config/ExchangeProProperties` | `@ConfigurationProperties` record bound from `exchangepro.*`, validated at startup, so bad config fails fast. |
| Env-var configuration | `application.yml` | Every environment-specific value is `${ENV_VAR:default}`; secrets have **no default**. `spring.config.import` also reads `../.env` for local development. |
| Schema management | `db/migration/V1__baseline.sql` | Flyway applies versioned SQL scripts in order and records them in `flyway_schema_history`. Hibernate runs with `ddl-auto=validate`, so it only **checks** the schema and never changes it. |
| Error handling | `common/error/GlobalExceptionHandler` | `@RestControllerAdvice` maps exceptions to RFC 9457 Problem Details with a stable `code` (`ErrorCode` enum), `timestamp` and `correlationId`. Unexpected errors return a generic message; details go only to the log. |
| Domain errors | `ExchangeProException`, `ResourceNotFoundException` | Expected business failures carry an `ErrorCode` that decides the HTTP status. |
| Request tracing | `common/web/CorrelationIdFilter` | Runs first on every request. Reuses a safe incoming `X-Correlation-Id` or generates a UUID, puts it in the SLF4J MDC (printed in every log line), echoes it in the response, and clears it afterwards because threads are pooled. Unsafe incoming IDs are rejected to prevent log injection. |
| Time | `config/ClockConfig` | A `Clock` bean is injected wherever "now" is needed, so tests can freeze time. This becomes essential for order timestamps and price-time priority. |
| Health | Spring Boot Actuator | `/actuator/health` includes a DB check; `/liveness` and `/readiness` probes are ready for container orchestration. |
| System status | `system/SystemStatusService` | Runs `SHOW server_version`, asks Flyway for the current schema version, and reports the market-data mode. A database failure produces `DOWN` rather than an HTTP 500, so the UI can show what is broken. |
| Market-data safety | `marketdata/MarketDataMode`, `config/MarketDataModeGuard` | `SIMULATION` is labelled `SIMULATED DATA` and `realTime=false`. Starting in `REAL` mode is refused because no licensed provider exists. |
| API docs | `config/OpenApiConfig` + Springdoc | Generates the OpenAPI spec from controllers, served with Swagger UI. |

## 4. Authentication and authorization (Phase 2)

### Token model

```
 Browser                                   Backend                              PostgreSQL
 ───────                                   ───────                              ──────────
 POST /auth/login {email,password} ───────► BCrypt verify ─────────────────────► users
                                           issue JWT (15 min, HS256)
                                           issue refresh token (random 256 bit) ─► refresh_tokens (SHA-256 hash)
 ◄─── 200 {accessToken}  +  Set-Cookie: ep_refresh=…; HttpOnly; Secure; SameSite=Strict; Path=/api/v1/auth

 GET /accounts/me  Authorization: Bearer <JWT> ─► verify signature/expiry/issuer (no DB lookup)

 (JWT expired → 401)
 POST /auth/refresh  (cookie sent automatically) ─► lock token row (SELECT … FOR UPDATE)
                                                    revoke it (ROTATED), issue successor in same family
 ◄─── 200 {new accessToken} + new cookie
```

| Token | Format | Lifetime | Stored in browser | Stored on server | Revocable |
|-------|--------|----------|-------------------|------------------|-----------|
| Access | JWT (HS256): `sub`, `roles`, `iss`, `iat`, `exp`, `jti` | 15 min | JS memory (Zustand) only | nowhere | no (expires) |
| Refresh | 32 random bytes, base64url | 7 days | `HttpOnly` cookie | SHA-256 hash | yes |

**Why this split?** Access tokens are verified without a database lookup (fast, stateless), but cannot be revoked,
so they are short-lived. The refresh token is revocable and lives where JavaScript cannot read it.

**Rotation & reuse detection.** Each refresh revokes the presented token and issues a new one in the same
*family*. An honest client never presents a revoked token; if a `ROTATED` token is presented, it was copied, so
the whole family is revoked (`noRollbackFor` keeps that revocation committed even though the request fails).
The row lock makes concurrent refreshes of the same token succeed at most once (tested). The frontend prevents
false positives: one in-flight refresh per tab, and the Web Locks API serialises refreshes across tabs.

### Defences

| Threat | Defence |
|--------|---------|
| Password database leak | BCrypt cost 12, per-password salt; 72-byte limit enforced instead of silent truncation |
| Refresh-token database leak | Only SHA-256 hashes stored |
| XSS stealing tokens | Refresh token `HttpOnly`; access token never in localStorage |
| CSRF | API uses `Authorization` header; refresh cookie is `SameSite=Strict` and path-scoped |
| User enumeration | Identical error for unknown e-mail and wrong password; dummy BCrypt check equalises timing |
| IDOR (reading others' data) | No user ids in URLs; `@CurrentUserId` comes from the verified token |
| Privilege escalation | Registration always creates `USER`; unknown JSON fields rejected; admin URL rule + `@PreAuthorize` |
| Duplicate registration race | `UNIQUE(email)` constraint; violation mapped to 409 (tested with 8 concurrent requests) |
| Forged / expired / foreign tokens | Signature, algorithm, expiry and issuer validated |

### Data model (V2)

```
users (id PK, email UNIQUE lower-case, password_hash, display_name, role CHECK IN (USER,ADMIN),
       enabled, created_at, updated_at, version)
  │1
  │1
accounts (id PK, user_id UNIQUE FK, currency='INR', available_balance NUMERIC(19,4) ≥ 0,
          reserved_balance NUMERIC(19,4) ≥ 0, created_at, updated_at, version)

users 1 ── * refresh_tokens (id PK, user_id FK, family_id, token_hash UNIQUE, issued_at, expires_at,
                             revoked_at, revocation_reason, replaced_by, client_ip, user_agent, version)
```

Registration inserts `users` and `accounts` in one transaction (`AccountService.openAccount` uses
`Propagation.MANDATORY`, so it cannot run outside the registration transaction).

## 5. Market data (Phase 3)

```
                         ┌───────────────────────── market-sim thread (single writer) ──────────────────────────┐
 InstrumentService ───►  │ SimulatedMarketDataProvider.tick()  every 1 s                                         │
 (43 instruments)        │   for each instrument: PricePath.step() → SimulatedInstrument (forming 1m/1d candle)  │
                         │   ├─► LiveMarketState.publish(immutable snapshot)  ◄── HTTP threads read (no locks)   │
                         │   ├─► CandleRepository: closed 1m candle INSERT, forming 1d candle UPSERT (per minute)│
                         │   └─► MarketDataListener → MarketDataBroadcaster → STOMP /topic/market/quotes        │
                         └───────────────────────────────────────────────────────────────────────────────────────┘
 Browser: REST snapshot (/market/overview) → Zustand market store ← WebSocket batches (newer asOf wins)
```

**Price model.** Per instrument, the log price follows an Ornstein–Uhlenbeck process (mean-reverting geometric
Brownian motion): `d ln P = θ(ln P_ref − ln P)dt − σ²/2 dt + σ√dt·Z`. σ = the instrument's annual volatility;
θ keeps long runs near the seed reference price; `dt` = real seconds × time scale ÷ seconds per year. The model
uses `double` internally (a statistical process), but every emitted price is a `BigDecimal` snapped to the
₹0.05 tick grid. A `SplittableRandom` seeded with `seed ⊕ hash(symbol)` makes paths reproducible.

**History.** On the first start, `HistoryGenerator` walks the same price path forward: 30-minute steps for a
year of daily candles, then 15-second steps for 24 hours of 1-minute candles. Live simulation continues from the
last generated price, so history and live data join seamlessly.

**Candles.** Only `1m` and `1d` are stored (`candles` table, PK = instrument + timeframe + open time). 5m/15m/1h are
computed by PostgreSQL with `date_bin(..., origin = midnight IST)`, so hourly bars align to IST hours. The API
appends the in-memory forming candle so the last bar is always current.

**Provider abstraction.** `MarketDataProvider` is the seam for a future real-data provider. `REAL` mode is refused
at startup until a provider whose licence permits free multi-user display is integrated.

**WebSocket security.** STOMP clients may only SUBSCRIBE to `/topic/market/**` and may never SEND. Without that
rule a simple broker relays client messages to all subscribers, letting anyone broadcast fake prices (tested).

## 6. Matching engine (Phase 4)

```
 submit(order) ─► MatchingEngineService ── partition = floorMod(hash(symbol), N) ──┐
                                                                                  ▼
        ┌─ partition 0 (1 thread, bounded FIFO queue) ─► MatchingEngine[RELIANCE], MatchingEngine[TCS] …
        ├─ partition 1 (1 thread, bounded FIFO queue) ─► MatchingEngine[INFY] …
        └─ partition N-1 …
                       each MatchingEngine owns one OrderBook and a per-instrument sequence counter
 result: CompletableFuture<MatchResult>   +   EngineEventListener.onEvents(symbol, events)  (Phase 5/6)
```

**Order book** (`orderbook.OrderBook`): `TreeMap<price, PriceLevel>` for bids (descending) and asks (ascending);
each `PriceLevel` is a `LinkedHashMap<orderId, BookOrder>` — FIFO iteration for time priority plus O(1) removal
for cancels; a `HashMap<orderId, BookOrder>` index finds an order to cancel. Best price is O(log P) for P price
levels.

**Algorithm** (`matching.MatchingEngine.match`):

```
while incoming has quantity left:
    maker = best order on the opposite side          # best price, then earliest sequence
    if none, or incoming is LIMIT and maker.price is worse than its limit: stop
    qty = min(incoming.remaining, maker.remaining)
    trade qty at maker.price                           # resting order sets the price
    emit TradeExecuted, maker fill event, taker fill event
LIMIT remainder → rests in the book (OPEN / PARTIALLY_FILLED)
MARKET remainder → cancelled (INSUFFICIENT_LIQUIDITY); MARKET with no liquidity at all → REJECTED
```

**Time priority by sequence number, not clock.** Two orders can share a millisecond; a per-instrument counter
cannot tie, and it also numbers every event (gapless), which later lets consumers detect lost or duplicated events.

**Why single-writer?** Matching must be serial per book (each decision depends on the previous one). Instead of
locking a shared book, each book has exactly one owner thread, so the engine code is lock-free, deterministic and
easy to reason about; parallelism comes from running different instruments on different threads. Tests verify
that only one thread ever touches a given instrument and that a concurrent run equals a single-threaded replay.

**Safety rails:** validation with explicit `RejectReason`s (lot size, tick size, quantity/price caps, missing
fields, market-with-price, duplicate order id within a 100 000-order window); owner check on cancel; bounded queues
(`MatchingEngineBusyException` → HTTP 503 in Phase 5).

**Verification:** rule tests per requirement; differential fuzzing (real engine vs a naive list-scanning reference,
5 seeds × 30 000 operations, invariants checked after every step); concurrency tests (16 producer threads × 8
instruments, cancel-vs-fill races, back-pressure, partition isolation); benchmark harness.

## 7. Trading, ledger and settlement (Phase 5)

### One order = one transaction, on the instrument's engine thread

```
HTTP thread                                   engine thread for the symbol (single writer)
-----------                                   -------------------------------------------------
validate (OrderValidator, 422)                BEGIN
idempotency fast path (replay)                  idempotency check (replay or continue)
resolve account from JWT                        preview = engine.preview(order)   (no change)
engine.run(symbol, task) ──────────────────►    lock accounts {owner + makers} ORDER BY id  (FOR UPDATE)
wait (timeout → 503, retry same key)            INSERT order                (UNIQUE(account, key))
                                                reserve cash (BUY) / shares (SELL) or REJECT
                                                engine.submit(order)        (in-memory match)
                                                for each trade: ledger, positions, orders, trade row
                                                release leftovers, save engine sequence, audit
                                              COMMIT          on any exception: ROLLBACK + rebuild book
```

**Why on the engine thread?** Matching and settlement then happen in exactly the engine's order, so positions,
average prices and realized P&L are applied in the same sequence the trades happened, and the preview made just
before matching is guaranteed to equal the real execution (nothing else touches that book in between).

**Memory and database cannot disagree.** The database is the source of truth; the book is a copy of the open
orders. If the transaction fails, `MatchingEngineService` discards the engine and reloads it from the database
(`PersistentBookLoader`). If even that fails, the instrument is halted. At start-up every book is loaded the
same way, keeping original time priority (`engine_sequence`), and `matching_engine_state` continues the
sequence.

**Deadlock-free locking.** Accounts are shared by all instruments, so two engine threads may need the same
accounts. Every transaction locks all the accounts it will touch *up front*, in ascending id order. The preview
tells us the counterparties before matching. With one global lock order, a cycle of waiting transactions
cannot form. Positions need no row locks, because a symbol's positions are only written by that symbol's thread.

### Money: double-entry ledger

| Event | Entries (sum = 0) |
|-------|-------------------|
| Account opened | SYSTEM_FUNDING −100000 · CASH_AVAILABLE +100000 |
| BUY placed (10 @ 101) | CASH_AVAILABLE −1010 · CASH_RESERVED +1010 |
| Fill 10 @ 100 | buyer CASH_RESERVED −1010 · buyer CASH_AVAILABLE +10 (price improvement) · seller CASH_AVAILABLE +1000 |
| Cancel / leftover | CASH_RESERVED −x · CASH_AVAILABLE +x |

`accounts.available_balance/reserved_balance` are a fast projection updated in the same transaction. The
reconciliation report recomputes them from the ledger and from the open orders' `reserved_amount`.

### Safeguards

| Risk | Defence (Java + database) |
|------|---------------------------|
| Double spending | row lock + balance check before reserving; `CHECK (available_balance >= 0)` |
| Overselling / short selling | shares reserved before matching; `CHECK (0 <= reserved_quantity <= quantity)` |
| Duplicate orders | `Idempotency-Key` + `UNIQUE (account_id, idempotency_key)`; request fingerprint detects key reuse |
| Duplicate settlement | trade id primary key + `UNIQUE (symbol, engine_sequence)`, inserted in the settlement transaction |
| Unbalanced money | `LedgerService` check + deferred constraint trigger at commit; ledger and audit tables append-only |
| Finished order still holding cash | `CHECK (status IN (OPEN, PARTIALLY_FILLED) OR reserved_amount = 0)` |
| Race conditions | single writer per book; sorted account locks; tests fire requests simultaneously |

### Positions and P&L

Positions store `cost_basis` (exact total cost of the shares held) instead of a rounded average. Average price =
cost basis / quantity. A sale removes a proportional part of the cost (average-cost method); selling the last
share removes exactly the remaining cost, so rounding never accumulates. Realized P&L = proceeds − cost removed.
Unrealized P&L = quantity × latest simulated price − cost basis.

### Simulated liquidity

New users have cash but no shares, so a system `MARKET_MAKER` account (disabled system user, cannot log in)
is created with virtual cash and share inventory (issuance audited). Every 15 s it keeps 2 bids and 2 asks
around the simulated bid/ask, re-quoting only when a quote drifts > 0.10 % and never crossing itself. It uses the
public `TradingService`, so it obeys exactly the same rules as users.

## 8. Events, Kafka and Redis (Phase 6)

```
 order transaction (engine thread)                      outbox-relay thread
 ─────────────────────────────────                      ───────────────────
 orders, trades, ledger, positions ─┐                   SELECT … FOR UPDATE SKIP LOCKED
 INSERT outbox_events (same tx)  ───┴─ COMMIT ────────► send to Kafka (acks=all, idempotent producer)
                                                        mark published · stop batch at first failure
                                                                 │
        ┌────────────────────────────────────────────────────────┴───────────────┐
   exchangepro.orders  (key = account)   exchangepro.trades (key = symbol)   exchangepro.balances
        │                                                                     (consumers: Phase 8)
   NotificationConsumer ── processed_events + notification in ONE tx ── duplicate? skip
        │ fails → retry 0.5 s, 1 s, 2 s … → exchangepro.orders.DLT      poison → DLT immediately

 simulator ── MarketPriceUpdated (no outbox, latest wins) ──► exchangepro.market-prices (compacted)
                                                              └─► PriceCacheConsumer ─► Redis (newest only)
```

**Why an outbox?** A database commit and a Kafka send cannot be atomic together. Writing the event as a row
in the business transaction means an event exists exactly when its change was committed; the relay turns that
into at-least-once delivery. A crash between "Kafka acknowledged" and "marked published" re-sends the event,
which is why every consumer is idempotent. We never claim exactly-once end to end.

**Ordering.** Events are published in `sequence_number` order and the relay stops at the first failure, so a
later event is never published before an earlier one. Keys (account id for orders/balances, symbol for trades
and prices) keep each entity's events on one partition, and Kafka preserves order within a partition.

**Idempotency, two ways.** The notification consumer records the event id in `processed_events` in the same
transaction as the notification (a duplicate finds the row and does nothing). The price cache needs no table:
its Lua script only stores a price that is newer than the stored one.

**Retries and dead letters.** Spring Kafka's `DefaultErrorHandler` retries a failing record with exponential
back-off (the partition pauses, so order is kept), then publishes it to `<topic>.DLT` with the exception in
headers and commits the offset. `PoisonEventException` (bad JSON, unknown type, newer schema version) skips the
retries. Offsets are committed per record after successful processing (`ack-mode: record`).

**Versioning.** Every message has an envelope with `eventType` and `eventVersion`. Adding optional fields keeps
the version (consumers ignore unknown fields); breaking changes bump it, and consumers dead-letter versions they
do not understand instead of misreading them.

**Redis, and why.** Each use is something that must be shared by all backend instances:

| Use | Strategy | If Redis is down |
|-----|----------|------------------|
| Rate limiting (orders per user, auth per IP) | token bucket, atomic Lua script, Redis clock | requests allowed (fail open), metric + warning |
| Instrument master data | cache-aside (`@Cacheable`), TTL 1 h, typed JSON (no polymorphic types) | read from PostgreSQL |
| Latest simulated price | write-through by Kafka consumer, newest-wins | portfolio uses in-memory price; else shows no price |

**Not added on purpose:** no Kafka transactions / exactly-once streams (the outbox + idempotent consumers are
simpler and sufficient), no separate microservices, no Redis for data that must survive (PostgreSQL stays the
source of truth).

**Monitoring.** Health components `kafka` (cluster reachable), `redis`, `outbox` (DOWN if an event waits > 1
min). Metrics: `exchangepro.outbox.pending`, `exchangepro.outbox.oldest.age.seconds`,
`exchangepro.outbox.published`, `exchangepro.outbox.publish.failures`, `exchangepro.events.consumed{consumer,
outcome}`, `exchangepro.events.dead.lettered{topic}`, `exchangepro.ratelimit.rejected{policy}`,
`exchangepro.ratelimit.errors`.

## 9. Real time (Phase 8)

```
 browser ──WS /ws── STOMP CONNECT {Authorization: Bearer jwt}
                    WebSocketAuthInterceptor: verify JWT, user enabled, <= 5 sessions
                    principal name = ACCOUNT id
   SUBSCRIBE /topic/market/{quotes|orderbook/S|trades/S}   (public)
   SUBSCRIBE /user/queue/{orders|trades|balance}            (rewritten by Spring to THIS session's queue)
   SEND ........................................ refused

 outbox → Kafka (orders, balances, trades) ──► RealtimeEventRelay (own consumer group per instance, latest offset)
        convertAndSendToUser(accountId, /queue/orders, ...)   only if that account is connected here
        trade → public tape (no ids) + private fill to buyer and seller
 OrderProcessor COMMIT ─► BookChangeListener ─► OrderBookBroadcaster (dirty set, flush every 250 ms,
                                                 snapshot taken on the engine thread, only if subscribed)
 WebSocketSessionRegistry: closes sessions whose token expired (code 4001); client refreshes token, reconnects
```

**Isolation.** The server decides who receives a private message: the principal is created from the verified
token at CONNECT, and `/user/queue/x` is resolved by Spring to a destination unique to that session. A client
cannot subscribe to `/user/{someone-else}/...` or to raw `/queue/...` names (refused), and cannot send at all.
Public messages never contain account or order ids. `RealtimeIT` checks all of this with several concurrent
users.

**Why the principal is the account id.** Every event already carries the account id, so routing a push needs
no database lookup per event, and an event can only reach the connections of that account.

**Pushes are notifications, not the record.** They describe committed changes (they come from the outbox via
Kafka) and the client uses them to update or re-fetch cached data; the REST API stays the source of truth, so
a missed push is repaired by the next fetch.

**Connection management.** STOMP heartbeats every 10 s both ways; send-time and buffer limits drop clients
that cannot keep up; token-expiry closing; per-user session cap; client reconnects with exponential back-off
(1 s → 30 s) and re-subscribes everything.

**Leaderboard.** Return on virtual capital = (cash + holdings at the simulated price − opening balance) /
opening balance. Ranked every 30 s; only accounts with at least one trade; never the market maker or admins;
other users see display name, rank, % and trade count only.

## 10. Frontend structure

```
src/
  components/   reusable presentational components (ui/ = generic primitives)
  pages/        one component per route; composes components + hooks
  layouts/      application shells (header, footer, <Outlet/>)
  hooks/        data hooks wrapping TanStack Query (useSystemStatus)
  services/     HTTP layer: apiClient (fetch + Problem Details → ApiError), per-domain API objects
  stores/       client state with Zustand (from Phase 2/7)
  types/        TypeScript mirrors of backend DTOs
  utils/        pure functions (formatting)
  charts/       chart components (from Phase 3/7)
  styles/       Tailwind entry + design tokens
  test/         test setup and helpers
```

**Data flow:** `page → hook (TanStack Query) → service → apiClient → fetch`. Components never call `fetch`
directly and contain no business rules. They render state that hooks and services provide.

**Server state vs client state:** data owned by the backend (balances, orders, prices) lives in the TanStack Query
cache, which handles caching, refetching and loading/error states. Zustand is reserved for pure UI/client state
(e.g. the auth session and the selected instrument).

**Trading terminal (Phase 7).** `TradePage` composes independent panels, each owning its query: chart
(`useCandles`), order book (`useOrderBook`, 2 s), recent trades (3 s), open orders (5 s), portfolio (10 s),
account, watchlist. The live quote comes from the WebSocket store. Panels fail and retry independently, so one
slow endpoint never blanks the terminal. Polling intervals live in one place (`POLL` in `useTrading.ts`) and
are replaced by pushes in Phase 8.

**Money in the browser.** `utils/decimal.ts` turns API decimal strings into BigInt counts of 1/10,000 and back,
so order values, comparisons with the available cash and tick checks are exact. Formatting passes strings
straight to `Intl.NumberFormat`.

**Placing an order.** The ticket validates locally (`utils/orderForm.ts`), optionally confirms in a native
`<dialog>`, and sends `Idempotency-Key` = a UUID generated per order. TanStack Query retries only when the
outcome is unknown (no response, `TRADING_BUSY`) and reuses the same variables, therefore the same key; the
backend then returns the original order instead of placing another. A new key is created after a definitive
answer.

**Design tokens:** the palette is defined once in `styles/index.css` (`@theme`). Components use semantic utilities
(`bg-surface`, `text-fg-muted`, `text-up`, `text-down`, `border-line`) rather than hex codes.

## 11. Testing strategy

| Level | Tool | Example |
|-------|------|---------|
| Unit | JUnit 5, Mockito, AssertJ | `SystemStatusServiceTest` mocks JDBC to test the DOWN path |
| Web slice | `@WebMvcTest` + MockMvc | `SystemStatusControllerTest` covers JSON shape, correlation header and CORS |
| Integration | `@SpringBootTest` + embedded PostgreSQL 16 | `ExchangeProApplicationIT` boots the full app, runs Flyway, calls real HTTP endpoints |
| Financial integration | `@SpringBootTest` over HTTP | `TradingIT` (settlement, P&L, idempotency, isolation), `TradingConcurrencyIT` (simultaneous double-spend, oversell, duplicate-key, multi-user conservation, restart) |
| Messaging integration | Testcontainers Kafka + Redis | `EventsIT`: outbox atomicity, duplicate deliveries, consumer and relay restarts, dead letters, price cache, rate limits, health/metrics |
| Real-time integration | STOMP client over real WebSocket | `RealtimeIT`: auth/expiry/session cap, refused subscriptions and sends, concurrent traders receive only their own pushes, public tape without ids, book pushes |
| Frontend unit/component | Vitest, Testing Library | `SystemStatusPage.test.tsx` covers loading, data, DB down, backend unreachable and refresh |

Naming: `*Test` runs in `mvn test` (Surefire); `*IT` runs in `mvn verify` (Failsafe).

## 12. Decisions log

| # | Decision | Reason |
|---|----------|--------|
| D1 | Spring Boot **3.5.x** although 4.x exists | Project brief requires Boot 3.x. 3.5 is the latest 3.x line. |
| D2 | Zonky embedded PostgreSQL for integration tests (in addition to the planned Testcontainers) | Docker was not available on the development machine. Zonky runs the real PostgreSQL binaries without Docker, so tests still exercise the true database rather than H2. |
| D3 | Problem Details produced by our own `GlobalExceptionHandler`; Boot's `spring.mvc.problemdetails` stays disabled | Boot's built-in handler would take precedence for framework exceptions and omit our `code`/`correlationId` fields (caught by the integration test). |
| D4 | Added a `system` module (not in the original list) | Operational status is cross-cutting and belongs neither to `admin` (role-protected) nor `common` (no endpoints). |
| D5 | TypeScript 5.9 instead of 7.x | `typescript-eslint` does not yet support TypeScript 7. |
| D6 | jsdom 29 instead of 31 | jsdom 30+ requires Node ≥ 24.15; the development machine has Node 24.11. |
| D7 | Vite dev proxy for `/api` | Same-origin requests in development; mirrors a reverse proxy in production. CORS is still configured for direct access. |
| D8 | Spring Security OAuth2 resource server (Nimbus) for JWTs instead of a separate JWT library | Uses Spring's maintained, standard JWT validation; no extra dependency. |
| D9 | Opaque, hashed, rotating refresh tokens in an HttpOnly cookie | Revocable sessions; tokens unreadable by JavaScript and useless if the database leaks. |
| D10 | Money as `NUMERIC(19,4)` / `BigDecimal`, serialized as JSON strings | Exact decimal arithmetic end to end; JavaScript numbers are binary floats. |
| D12 | Dedicated single-thread executor for the simulator instead of `@Scheduled` | Single-writer guarantee; avoids sharing the WebSocket broker's task scheduler. |
| D13 | Store 1m + 1d candles, aggregate 5m/15m/1h in SQL | One source of truth; no duplicated rollups to keep consistent. |
| D14 | One WebSocket message per tick with all quotes | Constant message rate per client regardless of instrument count (~17 KB/s). |
| D15 | Chart library loaded lazily | Keeps the initial bundle small (chart chunk ≈ 55 KB gzipped). |
| D16 | Partitioned single-thread executors for matching | Lock-free, deterministic books; instruments in parallel; bounded memory. |
| D17 | Trade price = resting order's price | Standard exchange rule; incoming orders get price improvement, never a worse price. |
| D18 | Market order: reject if no liquidity, cancel unfilled remainder | Market orders never rest; nothing silently left open. |
| D19 | Benchmark as a tagged JUnit harness, not JMH | No extra build plugin; adequate for indicative numbers (JMH listed as future work). |
| D11 | Display names allow Unicode letters **and combining marks** | Devanagari and other Indic vowel signs are marks (`\p{M}`); without them Hindi names were rejected (caught by a test). |
| D20 | Settlement in the same transaction, on the engine thread | Matching order = settlement order; preview is exact; rollback + book rebuild keeps memory and DB identical. Costs throughput (one DB transaction per order). |
| D21 | Lock all involved accounts up front in id order | Prevents deadlocks between engine threads that share accounts. |
| D22 | Cash in a double-entry ledger; shares in positions | Ledger proves money is conserved; a securities ledger was not required and adds little here. |
| D23 | Cost basis instead of stored average price | Exact P&L without rounding drift. |
| D24 | System market maker for liquidity (user-approved) | Users start with cash only; without it no SELL orders could exist. |
| D25 | Account-dependent rejections stored as REJECTED orders (201), input errors as 422 | Rejections are part of order history and idempotent; malformed input is not an order. |
| D26 | Transactional outbox + polling relay instead of Kafka transactions | Atomic with the business transaction, simple to reason about; at-least-once is handled by idempotent consumers. |
| D27 | Prices published directly to Kafka (compacted), not via the outbox | Not tied to a DB transaction; only the latest value matters. |
| D28 | Relay sends one event at a time and stops at the first failure | Strict order; throughput is ample for this system. |
| D29 | Rate limiting fails open | An outage of a protective cache should not stop trading; it is logged and counted. |
| D30 | Testcontainers for Kafka/Redis, Zonky kept for PostgreSQL | Real brokers in tests; existing fast database setup unchanged. |
| D31 | Redis caches with typed serializers, no default typing | Avoids polymorphic-deserialization vulnerabilities. |
| D32 | Server-side watchlist (V6) instead of localStorage | "Connect every screen to the backend": follows the user across devices. |
| D33 | Polling with TanStack Query in Phase 7, pushes in Phase 8 | Correct data now; a single place to swap in WebSocket updates later. |
| D34 | BigInt decimal arithmetic in the UI | Order values and balance checks must match the backend exactly. |
| D35 | JWT in the STOMP CONNECT frame, not in the URL | Browsers cannot set WebSocket headers; tokens in URLs leak into logs. |
| D36 | Principal = account id; Spring user destinations | Routing without lookups; clients cannot address other users. |
| D37 | Private pushes from Kafka, per-instance consumer group at latest offset | Only committed changes; works across instances; no replay of history to browsers. |
| D38 | Coalesced full book snapshots instead of diffs | Simple, self-healing (a missed message is repaired by the next). |
| D39 | Leaderboard shows % return only | Ranking without exposing anyone's money or positions. |
| D40 | Separate Basic-auth filter chain for `/actuator/prometheus` | Scrapers have no user JWT; metrics stay closed when no password is configured. |
| D41 | Redis "disabled user" marker checked per request | Immediate lock-out despite stateless JWTs, fail-open if Redis is down (tokens still expire in 15 min). |
| D42 | Admin trading halt as an instrument flag, enforced at order entry | Resting orders stay cancellable; market data continues; no engine restart needed. |
| D43 | nginx in front of the SPA proxies `/api` and `/ws` | Same origin (no CORS), one place for security headers, metrics not exposed publicly. |
| D44 | Documented as NOT production-ready | Required production checks (TLS, HA, secrets management, independent security testing) have not been done. |
| D45 | Beginner's "AI Assistant" built from rules and a hand-written guide, not a language model | ₹0 budget; every number is calculated exactly (BigDecimal) from data; answers are reviewed text, so it cannot invent facts; it says "I don't know" below a match threshold; fully unit-tested. Trade-off: it only knows its 56 topics. |
