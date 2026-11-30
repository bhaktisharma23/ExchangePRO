# EXCHANGE PRO — Database

PostgreSQL 16. The schema is owned by Flyway migrations in
[`backend/src/main/resources/db/migration`](../backend/src/main/resources/db/migration) (V1–V7); Hibernate only
validates it (`ddl-auto=validate`). Money is `NUMERIC(19,4)`, timestamps are `TIMESTAMPTZ` (UTC), ids are UUIDs.

## Entity-relationship diagram

```mermaid
erDiagram
    users ||--o| accounts : "owns (traders only)"
    users ||--o{ refresh_tokens : "sessions"
    users ||--o{ watchlist_items : "watches"
    accounts ||--o{ orders : "places"
    accounts ||--o{ positions : "holds"
    accounts ||--o{ ledger_entries : "cash movements"
    accounts ||--o{ notifications : "receives"
    ledger_transactions ||--|{ ledger_entries : "balanced set (sum = 0)"
    instruments ||--o{ candles : "price history"
    instruments ||--o{ orders : "traded in"
    instruments ||--o{ trades : ""
    instruments ||--o{ positions : ""
    instruments ||--o| matching_engine_state : "engine sequence"
    instruments ||--o{ watchlist_items : ""
    orders ||--o{ trades : "buy side"
    orders ||--o{ trades : "sell side"

    users {
        uuid id PK
        varchar email UK "lower case"
        varchar password_hash "BCrypt"
        varchar display_name
        varchar role "USER | ADMIN"
        boolean enabled
    }
    accounts {
        uuid id PK
        uuid user_id FK,UK
        varchar kind "USER | MARKET_MAKER"
        numeric available_balance ">= 0"
        numeric reserved_balance ">= 0"
    }
    refresh_tokens {
        uuid id PK
        uuid user_id FK
        uuid family_id "rotation chain"
        varchar token_hash UK "SHA-256"
        timestamptz expires_at
        timestamptz revoked_at
    }
    instruments {
        uuid id PK
        varchar symbol UK
        numeric tick_size
        int lot_size
        boolean active
        boolean trading_enabled "admin halt"
    }
    candles {
        uuid instrument_id PK,FK
        varchar timeframe PK "1m | 1d"
        timestamptz open_time PK
        numeric open_high_low_close
        bigint volume
    }
    orders {
        uuid id PK
        uuid account_id FK
        varchar symbol FK
        varchar side_type_status
        bigint quantity "filled + cancelled + open"
        numeric limit_price
        numeric reserved_amount "0 when finished"
        bigint engine_sequence "time priority"
        varchar idempotency_key "UK with account_id"
    }
    trades {
        uuid id PK "engine trade id"
        varchar symbol FK
        numeric price
        bigint quantity
        uuid buy_order_id FK
        uuid sell_order_id FK
        bigint engine_sequence "UK with symbol"
    }
    positions {
        uuid id PK
        uuid account_id FK "UK with symbol"
        bigint quantity ">= 0"
        bigint reserved_quantity "<= quantity"
        numeric cost_basis
        numeric realized_pnl
    }
    ledger_transactions {
        uuid id PK
        varchar type "OPENING_BALANCE | ORDER_RESERVE | ORDER_RELEASE | TRADE_SETTLEMENT"
        uuid reference_id "order / trade / account"
    }
    ledger_entries {
        uuid id PK
        uuid transaction_id FK
        uuid account_id FK "null = SYSTEM_FUNDING"
        varchar bucket "CASH_AVAILABLE | CASH_RESERVED | SYSTEM_FUNDING"
        numeric amount "credit + / debit -"
    }
    audit_log {
        uuid id PK
        varchar action
        uuid actor_user_id
        uuid entity_id
        varchar correlation_id
        jsonb details
    }
    matching_engine_state {
        varchar symbol PK,FK
        bigint last_sequence
    }
    outbox_events {
        uuid id PK "= Kafka eventId"
        bigint sequence_number UK "publication order"
        varchar topic
        varchar message_key
        jsonb payload
        timestamptz published_at "null = pending"
    }
    processed_events {
        varchar consumer PK
        uuid event_id PK
    }
    notifications {
        uuid id PK
        uuid account_id FK
        uuid event_id UK
        varchar type
        timestamptz read_at
    }
    watchlist_items {
        uuid user_id PK,FK
        varchar symbol PK,FK
        timestamptz added_at
    }
```

## Tables by area

| Area | Tables | Written by |
|------|--------|-----------|
| Identity | `users`, `refresh_tokens` | auth/user modules |
| Money | `accounts`, `ledger_transactions`, `ledger_entries` | `AccountService` only (always with a ledger posting) |
| Trading | `orders`, `trades`, `positions`, `matching_engine_state` | `OrderProcessor`, on the instrument's engine thread, one transaction per order |
| Market data | `instruments`, `candles` | Flyway seed (instruments), simulator (candles) |
| Events | `outbox_events`, `processed_events`, `notifications` | outbox writer / relay, Kafka consumers |
| Other | `audit_log`, `watchlist_items` | every financial and admin action / watchlist API |

## Integrity enforced by the database

Rules hold even if application code has a bug; the offending transaction fails instead of storing bad data.

| Rule | Mechanism |
|------|-----------|
| Every ledger transaction sums to exactly zero | deferred constraint trigger `trg_ledger_balanced` (checked at COMMIT) |
| Ledger and audit history can never be edited or deleted | `BEFORE UPDATE OR DELETE` triggers |
| No negative cash, no negative or over-reserved shares (no short selling or overselling) | `CHECK` constraints on `accounts` and `positions` |
| An order is never filled + cancelled beyond its quantity; FILLED means fully filled; a finished order holds no reserved cash; only BUY orders reserve cash | `CHECK` constraints on `orders` |
| An engine trade is settled at most once | `trades` primary key + `UNIQUE (symbol, engine_sequence)` |
| An order is placed at most once per idempotency key | `UNIQUE (account_id, idempotency_key)` |
| An event is processed at most once per consumer | `processed_events` primary key |
| E-mails unique and lower case; one account per user; valid roles, sides, statuses, buckets | `UNIQUE` / `CHECK` constraints |

## Indexes

Every query the application runs was checked against the indexes (listed with reasons at the end of
`V7__admin_controls_and_indexes.sql`). Notable ones: the partial index `ix_orders_open_book` (open orders of one
book, in time priority: exactly what rebuilding an order book reads) and `ix_outbox_pending` (only unpublished
events).

## Migrations

| Version | Content |
|---------|---------|
| V1 | Baseline (Flyway history) |
| V2 | users, accounts, refresh_tokens |
| V3 | instruments (43 NSE equities, simulator parameters), candles |
| V4 | orders, trades, positions, double-entry ledger with triggers, audit_log, engine state; opening-balance backfill |
| V5 | outbox_events, processed_events, notifications |
| V6 | watchlist_items |
| V7 | `instruments.trading_enabled` (admin halt), monitoring and clean-up indexes |

A fresh database is built by running V1–V7 in order (verified in Phase 10: an empty PostgreSQL volume migrated
in 0.7 s). Backups and restore: [OPERATIONS.md §4](OPERATIONS.md#4-database-backups).
