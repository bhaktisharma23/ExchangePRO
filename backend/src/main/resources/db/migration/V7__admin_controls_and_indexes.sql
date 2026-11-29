-- =====================================================================
-- EXCHANGE PRO - V7: admin trading halt per instrument; indexes reviewed
-- against the queries the application actually runs (Phase 9).
-- =====================================================================

-- An administrator can halt trading in an instrument: new orders are refused, cancellations still work, market
-- data continues. (Different from "active", which removes the instrument from the platform altogether.)
ALTER TABLE instruments ADD COLUMN trading_enabled BOOLEAN NOT NULL DEFAULT TRUE;

-- Admin order monitoring: newest first, optionally per symbol.
CREATE INDEX ix_orders_created        ON orders (created_at DESC);
CREATE INDEX ix_orders_symbol_created ON orders (symbol, created_at DESC);

-- Admin trade monitoring and the public trade tape's time ordering.
CREATE INDEX ix_trades_executed        ON trades (executed_at DESC);
CREATE INDEX ix_trades_symbol_executed ON trades (symbol, executed_at DESC);

-- Admin user list (newest first).
CREATE INDEX ix_users_created ON users (created_at DESC);

-- Scheduled clean-up jobs delete by age.
CREATE INDEX ix_refresh_tokens_expires   ON refresh_tokens (expires_at);
CREATE INDEX ix_processed_events_age     ON processed_events (processed_at);

-- Already covered by earlier indexes (kept here as a record of the review):
--   orders by account            -> ix_orders_account_created (account_id, created_at DESC)
--   open orders of a book        -> ix_orders_open_book (partial, symbol + engine_sequence)
--   idempotency lookups          -> uq_orders_idempotency (account_id, idempotency_key)
--   trades per account (history, leaderboard) -> ix_trades_buy_account / ix_trades_sell_account
--   recent trades of a symbol    -> uq_trades_engine_sequence (symbol, engine_sequence), scanned backwards
--   positions of an account      -> uq_positions_account_symbol (account_id, symbol)
--   ledger statement             -> ix_ledger_entries_account (account_id, created_at DESC)
--   outbox relay                 -> ix_outbox_pending (partial, sequence_number)
