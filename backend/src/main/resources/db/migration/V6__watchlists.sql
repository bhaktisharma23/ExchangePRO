-- =====================================================================
-- EXCHANGE PRO - V6: per-user watchlists
-- =====================================================================
CREATE TABLE watchlist_items (
    user_id    UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    symbol     VARCHAR(20) NOT NULL REFERENCES instruments (symbol),
    added_at   TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (user_id, symbol)              -- a symbol can be on a user's list only once
);

CREATE INDEX ix_watchlist_user_added ON watchlist_items (user_id, added_at);
