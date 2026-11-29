# EXCHANGE PRO — Security and correctness review (Phase 9)

Scope: the backend, frontend, WebSocket layer, database and deployment configuration as of Phase 9.
Method: code reading plus automated checks (pattern searches over the source, `npm audit`, actionlint) and the
test suite, which exercises each control below against real PostgreSQL, Kafka and Redis. Each finding links to
the test that demonstrates it. **This is a self-review by the developer, not an independent audit or penetration
test.**

## Verdict

EXCHANGE PRO is a well-tested **simulation**. It is **not production-ready** as a real trading system, and
nothing in this repository should be read as claiming otherwise. The gaps are listed in §9.

## 1. Authentication

| Control | Evidence |
|---------|----------|
| Passwords hashed with BCrypt (cost 12); 8–72 chars, letter + digit; 72-byte BCrypt limit enforced | `PasswordPolicy`, `AuthFlowIT` |
| Same error and timing for unknown e-mail and wrong password (dummy BCrypt comparison) | `AuthService.login` |
| Access tokens: HS256 JWT, 15 min, issuer + expiry validated | `JwtConfig`, `AccessTokenServiceTest` |
| Refresh tokens: 256-bit random, stored as SHA-256, HttpOnly + Secure + SameSite=Strict cookie scoped to `/api/v1/auth`, rotated on every use, reuse revokes the whole family | `RefreshTokenServiceTest`, `AuthFlowIT` |
| Access token kept in memory only (never localStorage) | `authStore.ts` |
| Login, registration and refresh rate-limited per client IP (Redis token bucket) | `RateLimitFilterTest`, `EventsIT` |
| **New in Phase 9:** disabling a user takes effect immediately: refresh tokens revoked, still-valid access tokens refused via a Redis marker, WebSockets closed | `AdminIT.disablingAUserLocksThemOutImmediatelyEverywhere` |
| **New:** expired/revoked refresh tokens purged hourly (after 7 days) | `AdminIT.maintenanceDeletesLongExpiredRefreshTokensOnly` |

Residual risks: no multi-factor authentication; no per-account lockout (only per-IP limits); HS256 needs the
same secret everywhere tokens are verified (fine for one service, RS256 if verification moves elsewhere); no
password reset or e-mail verification.

## 2. Authorization and data isolation

| Control | Evidence |
|---------|----------|
| Deny by default: every route requires authentication unless explicitly public | `SecurityConfig` |
| Admin API protected twice: URL rule `/api/v1/admin/**` and `@PreAuthorize("hasRole('ADMIN')")` | `AdminIT.adminEndpointsAreForAdministratorsOnly` (403 for users, 401 anonymous) |
| User identity always from the verified token (`@CurrentUserId`), never from request parameters | all controllers |
| Another user's order: 404 (existence not revealed), cannot cancel | `TradingIT.usersCanNeitherSeeNorCancelOtherUsersOrders` |
| Public data never contains account/order ids (order book, trade tape); leaderboard shows only name, rank, % return, trade count | `MarketDepthAndWatchlistIT`, `RealtimeIT`, `LeaderboardIT` |
| An admin cannot disable their own account | `AdminIT.anAdministratorCannotDisableThemself` |
| Every admin action audited in the same transaction | `AdminIT` (audit rows asserted) |

## 3. Injection

- **SQL:** all queries use JPA parameters or JDBC bind parameters. A search of the source for SQL built from
  variables found only fixed fragments joined together (the admin filters in `AdminMonitoringService`); every
  value is still a bind parameter. `LIKE` input is escaped. Test: `AdminIT.ordersAndTradesOfAllUsersCanBeMonitoredAndFiltersAreInjectionSafe`
  sends `' OR '1'='1` and `; drop table users; --`, gets an empty result, and the table is intact.
- **JSON / deserialization:** unknown request fields are rejected; Redis caches use typed serializers without
  polymorphic type information (no gadget-chain deserialization); Kafka consumers parse into fixed records and
  dead-letter anything else.
- **XSS:** React escapes output; no `dangerouslySetInnerHTML`. The nginx CSP allows scripts only from the site
  itself (no inline scripts, no `eval`). API responses carry `Content-Security-Policy: default-src 'none'`.
- **Header spoofing:** `X-Forwarded-For` is ignored unless `FORWARD_HEADERS_STRATEGY=native`, and then trusted only
  from private-network proxies, so clients cannot fake their IP to dodge rate limits.

## 4. WebSocket security

| Control | Evidence |
|---------|----------|
| Access token required in STOMP CONNECT; invalid, expired or disabled → refused | `RealtimeIT.connectionsWithoutAValidAccessTokenAreRefused` |
| Origin allow-list on the handshake | same test (foreign origin refused) |
| Subscriptions only to public market topics and the caller's own `/user/queue/*`; another user's queue or raw `/queue/*` refused; clients can never SEND | `RealtimeIT.clientsCannotSubscribeToOtherUsersQueuesOrSendMessages` |
| Private pushes reach only the owner, also with several users trading concurrently | `RealtimeIT.simultaneousTradersEachReceiveTheirOwnUpdatesAndNothingElse` |
| Connections closed when the token expires; at most 5 per user; slow consumers dropped | `RealtimeIT` (expiry, session cap) |

## 5. Financial correctness

- Money is `BigDecimal` / `NUMERIC(19,4)` end to end, serialized as strings; the browser uses BigInt arithmetic.
  Searching the money-handling code for `double`/`float` found only the word "double-entry" in comments.
- Double-entry ledger: every transaction sums to zero (checked in Java and by a deferred database trigger);
  ledger and audit tables are append-only (triggers reject UPDATE/DELETE).
- Database constraints make impossible states fail: negative balances, overselling, over-filling, a finished
  order still holding reserved cash, duplicate settlement of an engine trade.
- Reconciliation (admin endpoint) recomputes balances from the ledger and open orders. **It was consistent after
  the k6 load test** (6,428 orders, 380 trades): ledger total 0.0000, 0 unbalanced transactions.
- Matching engine verified against a reference implementation (150,000 random operations).

## 6. Concurrency

- Single writer per instrument (one engine thread), so no shared mutable book state.
- Every order transaction locks all involved accounts up front, in id order, so deadlocks cannot occur.
- Tests fire simultaneous requests: 20 buys on one account across 10 instruments (exactly 10 accepted), 10 sells of
  the same shares (exactly 5), 10 retries with one idempotency key (exactly 1 order), 8 users trading at random
  (cash and shares conserved).

## 7. Data consistency

Transactional outbox (an event exists if and only if its change committed); idempotent consumers; order books
rebuilt from the database at start-up and after any failed transaction; idempotency keys on order placement;
restore drill verified (§4 of the operations guide).

## 8. Performance bottlenecks (measured and expected)

| Area | Observation |
|------|-------------|
| Order placement | One database transaction per order on the instrument's engine thread: p95 198 ms at about 4 orders/s per trader on one laptop. Throughput per instrument is bounded by DB latency, far below the in-memory engine (~190k orders/s). |
| Outbox relay | Sends events one at a time to preserve order; fine at this load (backlog drained immediately), a limit at very high rates. |
| Leaderboard | Full recomputation every 30 s (queries over all accounts and positions); acceptable for thousands of users, not millions. |
| Market maker | Creates new order rows when re-quoting; tables grow steadily (no archival yet). |
| WebSocket broker | In-memory simple broker: one instance only. |
| Admin counts | `count(*)` over orders/trades for paging; fine at this size, would need estimates at scale. |

Database indexes were reviewed against the queries the application runs (V7 adds admin, monitoring and clean-up
indexes; the others are listed in the migration as already covered).

## 9. Fixed during this review

- Trade monitoring returned HTTP 500: a Java text block silently dropped the leading space before `from` in the
  SQL. Found by testing against the running app, fixed, covered by `AdminIT`.
- `package-lock.json` (generated on Windows) did not install on Linux (`npm ci` failed in Docker and would have
  failed in CI). Regenerated on Linux; verified `npm ci` on both platforms.
- Access tokens of disabled users stayed valid for up to 15 minutes: now refused immediately.
- Missing security headers on API responses; refresh endpoint was not rate-limited; Prometheus endpoint needed
  protection: all added and tested.

## 10. Not production-ready: what would be needed

1. **TLS** termination (HTTPS/WSS) with HSTS; today nginx serves plain HTTP on localhost.
2. **Secrets management** (vault/KMS) instead of a `.env` file; key rotation for the JWT secret.
3. **High availability**: Kafka with 3 brokers and replication factor 3; PostgreSQL replication; an external STOMP
   broker (e.g. RabbitMQ) and a partitioned matching engine to run more than one backend instance.
4. **Point-in-time recovery** (WAL archiving) and scheduled, off-host, encrypted backups.
5. **Independent security testing**: penetration test, SAST/DAST in CI, Java dependency scanning (only npm
   runtime dependencies are scanned today).
6. MFA, account lockout, e-mail verification and password reset.
7. Alerting on the metrics in the operations guide, and log retention.
8. Capacity testing on production-like hardware (the k6 numbers come from one laptop).
9. Regulatory, legal and real-market-data work: out of scope for a simulation with virtual money.
