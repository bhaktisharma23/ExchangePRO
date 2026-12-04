# EXCHANGE PRO

**A multi-user stock-exchange and trading _simulation_ platform**, with a custom Java matching engine, a
double-entry ledger, Kafka events and real-time WebSockets.

Users register, receive ₹1,00,000 of **virtual** money, explore 43 NSE-listed equities, place market and limit
orders that are matched against other users and a simulated market maker, and follow their orders, balance,
portfolio and rank in real time. Administrators monitor and control the platform from an admin dashboard.

> ⚠️ **Simulation only.** EXCHANGE PRO never executes real trades and never handles real money. Every price is
> **synthetic** and labelled `SIMULATED DATA`; liquidity from the system market maker is labelled
> `SIMULATED LIQUIDITY`. The platform does **not** connect to NSE or BSE.

---

## Contents

1. [Project status](#project-status)
2. [Features](#features)
3. [Architecture](#architecture)
4. [Tech stack](#tech-stack)
5. [Repository layout](#repository-layout)
6. [Quick start with Docker](#quick-start-with-docker)
7. [Development setup](#development-setup)
8. [Environment variables](#environment-variables)
9. [Testing](#testing)
10. [Market data policy](#market-data-policy)
11. [Known limitations](#known-limitations)
12. [Future improvements](#future-improvements)
13. [Documentation](#documentation)

## Project status

| Phase | Scope | Status |
|------:|-------|--------|
| 1 | Project foundation and architecture | ✅ Complete |
| 2 | Authentication, users, virtual accounts | ✅ Complete |
| 3 | Instruments and market-data simulation | ✅ Complete |
| 4 | Custom Java matching engine | ✅ Complete |
| 5 | Trading APIs, double-entry ledger, portfolio | ✅ Complete |
| 6 | Kafka, Redis, transactional outbox | ✅ Complete |
| 7 | React trading interface | ✅ Complete |
| 8 | Real-time multi-user trading, leaderboard | ✅ Complete |
| 9 | Administration, monitoring, security hardening, Docker, CI | ✅ Complete |
| 10 | Final integration, testing, documentation | ✅ Complete |

This is a learning project, not a production system: see [Known limitations](#known-limitations) and the
[security review](docs/SECURITY_REVIEW.md) for what a real deployment would still need.

## Features

**Accounts and security**

- Registration and login; BCrypt passwords; 15-minute JWT access tokens plus rotating refresh tokens in an
  HttpOnly cookie (stored only as SHA-256 hashes, with reuse detection).
- Roles `USER` and `ADMIN`; deny-by-default authorization; users can only ever see their own data.
- Every new user gets a virtual account with ₹1,00,000.00 that is recorded in the ledger.
- Rate limits (orders per user; login, registration and refresh per IP), security headers, and immediate
  sign-out everywhere when an admin disables a user.

**Market data (SIMULATED)**

- 43 NSE-listed large-cap equities with search, sectors and details.
- A deterministic price simulator (seeded, mean-reverting) producing quotes, bid/ask, day range and volume, one
  year of daily and 24 hours of 1-minute history, and candles for 1m/5m/15m/1h/1d.

**Trading**

- MARKET and LIMIT orders, BUY and SELL; partial and full fills; cancellation; order and trade history.
- A custom **matching engine** with price-time priority (one writer thread per instrument partition; about
  190,000 orders/s in memory).
- An **idempotency key** on every order: a retried request never places a second order.
- Cash (BUY) or shares (SELL) reserved up front; no short selling, overselling or negative balances.
- A **double-entry ledger**: every movement of money is a balanced, append-only set of entries, enforced by
  database triggers.
- Portfolio with exact cost basis, average price, and realized and unrealized P&L.
- A simulated market maker quoting around every price, so users can trade immediately.

**Events and real time**

- A **transactional outbox** writes events (orders, trades, balances) to Kafka in the same transaction as the change.
- Idempotent consumers feed notifications, the Redis price cache and real-time pushes, with retries and
  dead-letter topics.
- An authenticated STOMP WebSocket:
  - public channels: quotes, order book, trade tape;
  - private channels: own order updates, fills, balance.
- A leaderboard ranked by % return, showing public fields only.

**User interface** (React)

- Trading terminal: chart, order book, trades, order ticket, open orders, funds, holdings.
- Pages: markets, instruments, watchlist, portfolio and performance, orders, trades, account statement,
  leaderboard, settings, notifications, system status.
- Exact decimal arithmetic in the browser (BigInt): there is no floating-point money anywhere.

**AI Assistant for beginners** (rule-based, ₹0: no language model)

- **Pros and cons, side by side, for every buy or sell.** They appear in the order confirmation, and on demand
  through "Pros & cons (AI Assistant)" in the order ticket. They are calculated from the stock's past SIMULATED
  prices:
  - trend against the 50-day average;
  - position in the 52-week range;
  - volatility, largest fall and today's move;
  - the order book (spread, whether a limit order is likely to fill);
  - the user's own cash and holdings (position size, concentration, profit or loss against the average price).
- **"Ask AI" chat** answers stock-market questions:
  - from a hand-written beginner guide of 56 topics: basics, orders, risk, analysis, the Indian market, this app;
  - with live figures when a stock is named ("tell me about TCS").
- **Honest by design:**
  - it never predicts prices or picks stocks, and explains why when asked;
  - it says "I don't know" instead of guessing;
  - every answer carries the disclaimer that it is **not 100% accurate and not financial advice**.

**Administration and operations**

- Admin dashboard: system health, ledger reconciliation, users (disable/enable), trading halts, all orders and
  trades, audit log.
- Monitoring: Prometheus metrics and a provisioned Grafana dashboard; JSON logs with correlation ids.
- Delivery and tooling: Docker images, a Docker Compose deployment, GitHub Actions CI, a k6 load test, and
  database backup/restore scripts.

## Architecture

```mermaid
flowchart LR
    B[Browser<br/>React SPA] -- HTTPS JSON + WebSocket --> N[nginx]
    N --> S[Spring Boot backend<br/>modular monolith]
    S --> P[(PostgreSQL<br/>source of truth)]
    S <--> K[[Kafka<br/>events]]
    S <--> R[(Redis<br/>cache, rate limits)]
    S -- metrics --> PR[Prometheus] --> G[Grafana]
```

The backend is a **modular monolith**: one deployable application with clear module packages. Placing an order
is **one PostgreSQL transaction**, run on the instrument's single engine thread:

1. Lock the involved accounts in id order (so deadlocks are impossible).
2. Reserve cash or shares.
3. Match.
4. Settle the trades in the ledger and positions.
5. Write the outbox events and the audit record.
6. Commit.

Kafka, Redis and the WebSocket push run **after** the commit and can never corrupt money.

Full explanation: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) (diagram, modules, 44 recorded design decisions)
and the narrative [docs/WALKTHROUGH.md](docs/WALKTHROUGH.md).

## Tech stack

| Layer | Technologies |
|-------|--------------|
| Backend | Java 21, Spring Boot 3.5, Maven wrapper, Spring Web MVC, Spring Security (JWT), Bean Validation, Spring Data JPA / Hibernate, Spring WebSocket (STOMP), Spring Kafka, Spring Data Redis, Actuator, Micrometer, Springdoc OpenAPI |
| Database | PostgreSQL 16, Flyway (migrations V1–V7) |
| Messaging and cache | Apache Kafka 3.9 (KRaft), Redis 7.4 |
| Frontend | React 19, TypeScript, Vite, Tailwind CSS 4, React Router 7, TanStack Query 5, Zustand, @stomp/stompjs, TradingView Lightweight Charts |
| Testing | JUnit 5, Mockito, AssertJ, MockMvc, Zonky embedded PostgreSQL, Testcontainers (Kafka, Redis), Awaitility, Vitest, Testing Library, k6 |
| Operations | Docker, Docker Compose, nginx, Prometheus, Grafana, GitHub Actions |

Everything is free and open source; the development budget was ₹0.

## Repository layout

```
ExchangePRO/
├── backend/                     Spring Boot application (Java 21, Maven wrapper)
│   ├── src/main/java/com/exchangepro/
│   │   ├── auth user account                identity and virtual accounts
│   │   ├── instrument marketdata            instruments, SIMULATED prices, candles
│   │   ├── matching orderbook               custom matching engine, book snapshots
│   │   ├── trading trade portfolio ledger   orders, settlement, positions, double-entry ledger
│   │   ├── events infrastructure            outbox, Kafka, Redis adapters
│   │   ├── realtime notification            WebSocket pushes, notifications
│   │   ├── leaderboard marketmaker watchlist
│   │   ├── admin audit system               administration, audit log, status, maintenance
│   │   └── common config                    errors, filters, security, configuration
│   ├── src/main/resources/db/migration/     Flyway SQL migrations V1–V7
│   ├── src/test/                            unit tests (*Test) and integration tests (*IT)
│   └── Dockerfile
├── frontend/                    React + Vite application (+ Dockerfile, nginx.conf)
├── monitoring/                  Prometheus configuration, Grafana provisioning and dashboard
├── loadtest/k6/                 k6 load test
├── scripts/                     backup-db.sh, restore-db.sh, e2e/verify.mjs
├── docs/                        architecture, database, API, operations, security, walkthrough
├── .github/workflows/ci.yml     continuous integration
├── docker-compose.yml           PostgreSQL, Kafka, Redis (+ profiles: app, monitoring)
└── .env.example                 environment variable template
```

## Quick start with Docker

Needs only **Docker Desktop** (free for personal and educational use; on Windows it uses WSL 2).

```bash
# 1. Create your local configuration and replace every "change-me" value with a random secret
cp .env.example .env
#    Generate a secret:  node -e "console.log(require('crypto').randomBytes(32).toString('base64'))"
#    Required for the full stack: POSTGRES_PASSWORD (= DB_PASSWORD), REDIS_PASSWORD, JWT_SECRET (>= 32 chars),
#    PROMETHEUS_SCRAPE_PASSWORD, GRAFANA_ADMIN_PASSWORD; optional ADMIN_EMAIL / ADMIN_PASSWORD for an admin user.

# 2. Build and start everything (database, Kafka, Redis, backend, frontend, Prometheus, Grafana)
docker compose --profile app --profile monitoring up -d --build

# 3. Wait until every service is healthy (first start: a few minutes; it generates price history)
docker compose --profile app --profile monitoring ps
```

| URL | What |
|-----|------|
| <http://localhost:8088> | The application (register a user, or sign in with your `ADMIN_EMAIL`) |
| <http://localhost:8180/actuator/health> | Backend health (direct) |
| <http://localhost:9090> | Prometheus |
| <http://localhost:3000> | Grafana (user `admin`, password `GRAFANA_ADMIN_PASSWORD`), dashboard "EXCHANGE PRO" |

- Stop the stack, keeping the data: `docker compose --profile app --profile monitoring down`.
- Delete all data as well: add `-v`.
- Only the infrastructure (PostgreSQL, Kafka, Redis, for development): `docker compose up -d`.

More (logs, upgrades, backups, troubleshooting): [docs/OPERATIONS.md](docs/OPERATIONS.md).

## Development setup

Prerequisites (all free): **JDK 21**, **Node.js 24** (or 22.13 and later), **Docker Desktop**. Maven does not need to be
installed: use the wrapper (`./mvnw`, or `mvnw.cmd` on Windows).

```bash
cp .env.example .env          # then set the passwords and JWT_SECRET
docker compose up -d          # PostgreSQL, Kafka, Redis (wait for "healthy")

cd backend
./mvnw spring-boot:run        # http://localhost:8080  (Swagger UI: /swagger-ui.html)

cd frontend                   # second terminal
npm install
npm run dev                   # http://localhost:5173  (proxies /api and /ws to :8080)
```

- Don't run the host backend and the containerized backend (`--profile app`) against the same database at the
  same time: both would run a matching engine.
- The first start on an empty database generates a year of simulated history, which can take a few minutes on
  a slow machine.

## Environment variables

All configuration comes from environment variables; no secret is in the source code.

- The template is [`.env.example`](.env.example). Copy it to `.env`, which is git-ignored and must never be
  committed.
- Docker Compose reads `.env` automatically. The backend reads real environment variables first, then
  `../.env`.

**Database, Kafka, Redis**

| Variable | Default | Description |
|----------|---------|-------------|
| `POSTGRES_DB` / `POSTGRES_USER` | `exchangepro` | Database and owner created in the container |
| `POSTGRES_PASSWORD` | _required_ | Database password (Compose) |
| `POSTGRES_PORT` | `5432` | Host port of PostgreSQL |
| `DB_URL` | `jdbc:postgresql://localhost:5432/exchangepro` | Backend JDBC URL (Compose sets its own) |
| `DB_USERNAME` / `DB_PASSWORD` | `exchangepro` / _required_ | Backend database credentials |
| `DB_POOL_MAX_SIZE` | `10` | HikariCP pool size |
| `KAFKA_PORT` | `9092` | Host port of Kafka |
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | Kafka brokers (Compose uses `kafka:19092` inside the network) |
| `KAFKA_TOPIC_PARTITIONS` | `3` | Partitions per topic, created at startup |
| `REDIS_HOST` / `REDIS_PORT` | `localhost` / `6379` | Redis address |
| `REDIS_PASSWORD` | _required_ | Redis password (Compose and backend) |

**Backend server and security**

| Variable | Default | Description |
|----------|---------|-------------|
| `SERVER_PORT` | `8080` | HTTP port |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:5173` | Allowed browser origins, comma-separated |
| `JWT_SECRET` | _required_ | HMAC key for access tokens, at least 32 characters |
| `JWT_ACCESS_TOKEN_TTL` | `PT15M` | Access-token lifetime (ISO-8601) |
| `REFRESH_TOKEN_TTL` | `P7D` | Session lifetime |
| `REFRESH_COOKIE_SECURE` | `true` | `Secure` flag of the refresh cookie (browsers accept it on `http://localhost`) |
| `ADMIN_EMAIL` / `ADMIN_PASSWORD` | _empty_ | Optional: creates this ADMIN user at startup if missing |
| `RATE_LIMIT_ENABLED` | `true` | Rate limiting (switch off only for experiments) |
| `FORWARD_HEADERS_STRATEGY` | `none` (`native` in Compose) | Trust `X-Forwarded-For` from private-network proxies |
| `API_DOCS_ENABLED` | `true` (`false` in Compose) | Swagger UI and `/v3/api-docs` |
| `HEALTH_SHOW_DETAILS` | `never` | Health details: `never`, `when-authorized` or `always` |
| `LOG_LEVEL_APP` | `INFO` | Log level of `com.exchangepro` |
| `SPRING_PROFILES_ACTIVE` | _empty_ | `json-logs` for JSON (ECS) log lines |

**Market data and trading**

| Variable | Default | Description |
|----------|---------|-------------|
| `MARKET_DATA_MODE` | `SIMULATION` | The only supported mode; `REAL` is refused at startup |
| `MARKET_SIMULATION_ENABLED` | `true` | Run the price simulator |
| `MARKET_SIMULATION_TICK_INTERVAL` | `PT1S` | Time between price updates |
| `MARKET_SIMULATION_TIME_SCALE` | `2` | Simulation speed |
| `MARKET_SIMULATION_SEED` | `20260101` | Random seed (same seed, same prices) |
| `MATCHING_PARTITIONS` | `4` | Matching-engine threads |
| `MARKET_MAKER_ENABLED` | `true` | Run the SIMULATED liquidity provider |
| `MARKET_MAKER_REFRESH_INTERVAL` | `PT15S` | How often it refreshes its quotes |
| `OUTBOX_RELAY_ENABLED` | `true` | Publish outbox events to Kafka |

**Docker deployment and monitoring**

| Variable | Default | Description |
|----------|---------|-------------|
| `BACKEND_PORT` / `FRONTEND_PORT` | `8180` / `8088` | Host ports of the containerized app |
| `PROMETHEUS_SCRAPE_PASSWORD` | _empty = endpoint off_ | Basic-auth password of `/actuator/prometheus` (user `prometheus`) |
| `PROMETHEUS_PORT` / `GRAFANA_PORT` | `9090` / `3000` | Host ports |
| `GRAFANA_ADMIN_PASSWORD` | _required for `monitoring`_ | Grafana `admin` password |

**Frontend**

| Variable | Default | Description |
|----------|---------|-------------|
| `VITE_DEV_BACKEND_URL` | `http://localhost:8080` | Target of the Vite dev proxy |
| `VITE_API_BASE_URL` | _empty = same origin_ | Absolute API URL for a separately hosted build |

## Testing

### Backend

Docker Desktop must be running.

```bash
cd backend
./mvnw test       # unit and web-slice tests (*Test), fast, no database
./mvnw verify     # also the integration tests (*IT)
```

The integration tests run on real infrastructure:

- **PostgreSQL 16**, via Zonky embedded PostgreSQL;
- **Kafka and Redis**, via Testcontainers.

They cover authentication, trading, ledger and settlement, concurrency (no double spending or overselling),
events, WebSockets and multi-user isolation, and the admin API.

Matching-engine benchmark (optional, about 30 s):

```bash
./mvnw test -Dtest=MatchingEngineBenchmark -Dsurefire.excludedGroups=
```

### Frontend

```bash
cd frontend
npm run typecheck && npm run lint && npm test && npm run build
```

> **Windows + Git Bash:** if Vitest reports `failed to find the current suite`, enter the folder with an
> upper-case drive letter (`cd "C:/ExchangePRO/frontend"`) or use PowerShell. This is a path quirk, not a test
> failure.

### End-to-end verification of a running deployment

`scripts/e2e/verify.mjs` drives the real system over HTTP and WebSocket. It makes 54 checks:

- registration and the opening ledger entry;
- market data;
- WebSocket authentication;
- market, limit and partial fills, idempotent replay and cancellation, with exact cash checks;
- ledger and portfolio arithmetic;
- private pushes and cross-user isolation;
- the AI assistant: side-by-side pros and cons, guide answers, no stock picks, "I don't know";
- admin functions: reconciliation, trading halt, disabling a user.

```bash
cd frontend && npm install && cd ..        # provides the STOMP client used by the script
node scripts/e2e/verify.mjs                # default http://localhost:8088; BASE_URL=... to change
```

The script needs `ADMIN_EMAIL` and `ADMIN_PASSWORD` in `.env` for the admin checks. It exits with status 1 if any
check fails.

### Load test

k6 must be installed, or run it with the `grafana/k6` Docker image. Usage is in
[`loadtest/k6/trading.js`](loadtest/k6/trading.js) and [OPERATIONS.md](docs/OPERATIONS.md).

Measured result on the development laptop: 13,143 requests in 2 minutes, 0 errors, order placement p95 198 ms.

### CI

[`.github/workflows/ci.yml`](.github/workflows/ci.yml) runs these on every push and pull request:

- backend `verify`;
- frontend audit, lint, typecheck, tests and build;
- Compose validation and the Docker image builds.

## Market data policy

The development budget is ₹0, and real market data is licensed. Therefore:

1. **SIMULATION is the only mode.** Prices, candles, volumes and bid/ask are generated by the platform and every
   price display carries the `SIMULATED DATA` label. Generated prices are never presented as genuine exchange
   prices. Instrument names and symbols are real (public information); their prices are not.
2. **REAL mode is only an interface.** It may be enabled only for a free source whose terms explicitly allow
   multi-user display and redistribution, with the source, attribution and last-updated time shown. No such
   provider is integrated. The backend **refuses to start** with `MARKET_DATA_MODE=REAL`.
3. **No scraping and no paid data.** No scraping of NSE/BSE websites, no paid APIs, no redistribution of personal
   API access.

## Known limitations

**Trading model**

- There is no self-trade prevention: a user's BUY can match their own SELL. It is settled correctly and shown as
  two fills.
- There are no fees, taxes, circuit limits, trading sessions or holidays.
  - Orders are good till cancelled.
  - The simulated market runs 24×7, with days in IST.
- A MARKET BUY that cannot afford all the liquidity in the book is rejected as a whole.
- The market maker's starting shares were issued once (audited as `SHARES_ISSUED`). Shares are tracked in
  positions and trades, not in the cash ledger.
- While the backend is stopped, no candles are produced; the simulator resumes from the last price.

**Scale and infrastructure**

- Throughput is bounded by one PostgreSQL transaction per order, far below the in-memory engine.
- The WebSocket broker is Spring's in-memory broker.
  - Private pushes work across instances, because they go through Kafka.
  - A multi-instance deployment would still need an external STOMP broker (for example RabbitMQ) for public
    order-book pushes.
- Real-time pushes are best effort: missed messages are not replayed, so screens re-read state over REST after
  a reconnect.
- Event delivery is at-least-once, with idempotent consumers. Only one outbox relay should run per database to
  keep strict ordering.
- The development setup has a single Kafka broker (replication factor 1), and Redis has no persistence (it holds
  only caches and counters).

**AI Assistant**

- It is rule-based, not a language model, so it only knows the topics in its guide (English only) and has no
  memory of earlier questions.
- It matched the right topic for about 84–90% of new phrasings it had not been tuned on (two test sets of 30
  and 25 questions). The rest got "I don't know" or a closely related topic.
- Its pros and cons describe the past of SIMULATED prices. They say nothing about real companies.
- Assistant requests are not rate-limited (like other read endpoints).

**Security and accounts**

- It is not production-ready ([security review §10](docs/SECURITY_REVIEW.md)):
  - no TLS termination;
  - secrets in a `.env` file instead of a secret manager;
  - no MFA;
  - login limits are per IP only.
- There is no password change or reset (no e-mail service on a ₹0 budget).
- The UI preferences (confirm orders, default order type) are stored per browser.

**Housekeeping**

- The leaderboard is recomputed every 30 s. Display names are public on it.
- The market maker's finished orders are not archived. `processed_events` rows are purged after 30 days.

## Future improvements

**Trading features**

- Self-trade prevention.
- Stop and stop-limit orders, time-in-force options (IOC, FOK, DAY), and trading sessions with an opening
  auction.
- Fees and taxes in the ledger.
- Corporate actions.
- Shares as a ledger asset, so share movements are double-entry too.

**Scale and reliability**

- An external STOMP broker relay and multiple backend instances.
- Sharding the matching engine across nodes.
- A replicated Kafka cluster and Redis persistence or a Redis cluster.
- Event replay on WebSocket reconnect (sequence numbers per user).
- Archiving old orders and trades; table partitioning for `ledger_entries` and `trades`.

**Security and accounts**

- A password reset and change flow, e-mail verification, MFA, and per-account login lock-out.
- TLS, a secret manager, and OpenTelemetry tracing.

**Product**

- A licensed real-time market-data provider behind the existing `REAL` mode interface, only if a free and
  redistributable one becomes available.
- Contests (timed leaderboard rounds) and portfolio history charts.

## Documentation

| Document | Contents |
|----------|----------|
| [docs/WALKTHROUGH.md](docs/WALKTHROUGH.md) | How the whole system works: the life of a user and an order |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | Architecture diagram, modules, matching engine, ledger, events, real time, frontend, decisions log |
| [docs/DATABASE.md](docs/DATABASE.md) | ER diagram, tables, integrity rules, indexes, migrations |
| [docs/API.md](docs/API.md) | REST endpoints, error codes, WebSocket destinations, Kafka topics |
| [docs/openapi.json](docs/openapi.json) | OpenAPI 3.1 specification (exported from the backend) |
| [docs/OPERATIONS.md](docs/OPERATIONS.md) | Docker deployment, monitoring, backups, load testing, troubleshooting |
| [docs/SECURITY_REVIEW.md](docs/SECURITY_REVIEW.md) | Threat model, controls, residual risks |

## License

This is an educational project. It is not affiliated with NSE, BSE or any broker.
