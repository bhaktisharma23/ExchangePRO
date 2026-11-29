# EXCHANGE PRO — Operations guide

How to deploy, monitor, back up and load-test EXCHANGE PRO. Everything here was run on the development machine
in Phase 9; results are quoted where relevant. This is a **simulation platform** (virtual money, simulated
prices); see the [security review](SECURITY_REVIEW.md) for what would still be needed before real use.

## 1. Deployment with Docker Compose

```bash
cp .env.example .env     # set POSTGRES_PASSWORD/DB_PASSWORD, REDIS_PASSWORD, JWT_SECRET (>= 32 chars),
                         # PROMETHEUS_SCRAPE_PASSWORD, GRAFANA_ADMIN_PASSWORD, ADMIN_EMAIL/ADMIN_PASSWORD
docker compose --profile app --profile monitoring up -d --build
docker compose --profile app --profile monitoring ps          # wait until healthy (first start: minutes)
```

| Service | URL (host) | Notes |
|---------|------------|-------|
| frontend (nginx) | http://localhost:8088 | the application; proxies `/api`, `/ws`, `/actuator/health` |
| backend | http://localhost:8180 | direct API for tools (k6); `/actuator/prometheus` needs Basic auth |
| Prometheus | http://localhost:9090 | scrapes the backend every 15 s |
| Grafana | http://localhost:3000 | user `admin`, password `GRAFANA_ADMIN_PASSWORD`; dashboard "EXCHANGE PRO overview" |
| PostgreSQL / Kafka / Redis | 5432 / 9092 / 6379 | infrastructure |

All ports are bound to `127.0.0.1`. Profiles: without any profile only PostgreSQL, Kafka and Redis start
(development: run the backend with `./mvnw spring-boot:run` and the frontend with `npm run dev`).

**Images.** `backend/Dockerfile`: multi-stage Maven build, Spring Boot layered jar on `eclipse-temurin:21-jre-alpine`,
non-root user, heap limited to 75 % of the container memory, liveness health check (486 MB image).
`frontend/Dockerfile`: Vite build served by `nginx-unprivileged` with security headers (CSP, frame denial,
no-referrer) and SPA routing (75 MB image).

**Deployment settings that differ from development** (set in `docker-compose.yml`): JSON logs
(`SPRING_PROFILES_ACTIVE=json-logs`), API docs off (`API_DOCS_ENABLED=false`), health details hidden,
`FORWARD_HEADERS_STRATEGY=native` (client IPs from nginx's `X-Forwarded-For`, trusted only from private networks),
CORS/WebSocket origin = the frontend origin.

**Do not run two backends against the same database**: each runs a matching engine and the market maker over the
same order books. (A horizontally scaled deployment needs engine partitioning and an external STOMP broker; see
the limitations in the README.)

## 2. Monitoring

- **Health**: `GET /actuator/health` (public; details hidden in deployment), `/actuator/health/liveness` and
  `/readiness` for orchestrators. Components: `db`, `kafka`, `redis`, `outbox` (DOWN when an event has waited
  more than 1 minute), disk space.
- **Metrics**: `/actuator/prometheus` (HTTP Basic, user `prometheus`, password `PROMETHEUS_SCRAPE_PASSWORD`; refused
  when unset). Admins can also read single metrics at `/actuator/metrics/{name}` with their JWT.
- **Custom metrics**: `exchangepro_orders_place_seconds` (histogram by status/type), `exchangepro_outbox_pending`,
  `exchangepro_outbox_oldest_age_seconds`, `exchangepro_outbox_published_total`, `exchangepro_outbox_publish_failures_total`,
  `exchangepro_events_consumed_total{consumer,outcome}`, `exchangepro_events_dead_lettered_total{topic}`,
  `exchangepro_websocket_sessions`, `exchangepro_websocket_refused_total{stage}`, `exchangepro_ratelimit_rejected_total{policy}`,
  plus JVM, HTTP server, Hikari, Kafka client and Tomcat metrics.
- **Grafana dashboard** (provisioned from `monitoring/grafana/dashboards/exchangepro-overview.json`): WebSocket
  sessions, outbox backlog, dead letters, heap, orders per second by outcome, order latency p50/p95/p99, HTTP rate
  and p95 by endpoint, outbox throughput, consumer outcomes, rate-limit rejections, database pool.
- **Admin dashboard** in the app (`/admin`): system overview, reconciliation, users, instruments, orders, trades,
  audit log.

Alerts worth adding in a real deployment: outbox oldest age > 60 s, any dead-lettered event, reconciliation not
consistent, p95 order latency > 1 s, 5xx rate > 1 %, Hikari pending > 0 for 1 minute.

## 3. Logging

Every request gets a correlation id (`X-Correlation-Id` header, generated if absent), put in the logging MDC and
returned in error responses, audit records and Kafka events. With the `json-logs` profile each line is an ECS JSON
object (`@timestamp`, `log.level`, `message`, `correlationId`, ...), ready for Loki/Elasticsearch. Secrets are never
logged (`toString()` of credential types masks them).

## 4. Database backups

**What must be protected**: PostgreSQL holds everything durable (users, accounts, ledger, orders, trades,
positions, audit). Redis is a cache and can be lost. Kafka holds events that are also in the outbox table until
published.

**Logical backup (verified in Phase 9)**

```bash
scripts/backup-db.sh                      # -> backups/exchangepro-YYYYMMDD-HHMMSS.dump (pg_dump custom format)
scripts/restore-db.sh backups/<file>      # restores into a NEW database "exchangepro_restore" (non-destructive)
scripts/restore-db.sh backups/<file> exchangepro   # replaces the live database (stop the backend first)
```

`pg_dump` reads a single consistent snapshot, so a backup taken during trading is consistent: in the Phase 9 test
the restored ledger summed to exactly 0. The script also checks that `pg_restore` can read the dump.

**Recommended policy for a real deployment**

| What | How | Retention |
|------|-----|-----------|
| Nightly logical dump | `backup-db.sh` from cron, copied off the host (object storage) | 30 days |
| Point-in-time recovery | WAL archiving (`archive_mode=on`, e.g. pgBackRest/WAL-G) + weekly base backup | 7-14 days |
| Restore drill | restore the latest dump into a scratch database and run the admin reconciliation | monthly |

After any restore, run the admin **reconciliation** (`GET /api/v1/admin/ledger/reconciliation`): it proves the
ledger balances and that balances, open orders and positions agree. Encrypt dumps at rest; they contain e-mail
addresses and password hashes.

## 5. Continuous integration

`.github/workflows/ci.yml` (validated with actionlint): backend `./mvnw verify` (unit + integration tests with
embedded PostgreSQL and Testcontainers Kafka/Redis), frontend `npm audit` (runtime dependencies, high severity),
lint, typecheck, tests and build, then `docker compose config` and both image builds. The workflow has not run
on GitHub yet (it runs on your first push).

## 6. Load testing (k6)

```bash
docker compose --profile app up -d
docker run --rm -i -e BASE_URL=http://host.docker.internal:8088 --add-host host.docker.internal:host-gateway \
  grafana/k6:1.1.0 run - < loadtest/k6/trading.js
```

Scenario: 20 users browsing (overview, order book, trades, search) and 8 traders placing and cancelling limit
orders with occasional market buys, for 2 minutes, through nginx. Thresholds: failures < 1 %, browse p95 < 500 ms,
order placement p95 < 800 ms, checks > 99 %.

**Result on the development laptop (Docker Desktop, everything on one machine)**

| Metric | Value |
|--------|-------|
| Requests | 13,143 in 2 min (≈ 108 requests/s), 0 failed |
| Browse latency | median 15 ms, p95 108 ms, p99 201 ms |
| Order placement latency | median 43 ms, p95 198 ms, p99 308 ms |
| Afterwards | reconciliation consistent, outbox empty |

The first run failed its thresholds (1.4 % errors): all were `429` from the order rate limiter because the script
mapped two virtual users to the same account. The limiter behaved correctly; the script was fixed. These numbers
describe one laptop, not a capacity guarantee; the order path is bounded by one database transaction per order.
