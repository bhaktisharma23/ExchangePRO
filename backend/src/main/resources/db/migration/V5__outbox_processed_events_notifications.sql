-- =====================================================================
-- EXCHANGE PRO - V5: transactional outbox, consumer de-duplication,
--                    user notifications
-- =====================================================================

-- ------------------------------------------------------------------ outbox
-- Events are written here IN THE SAME TRANSACTION as the business change
-- (order, trade, balance). A separate relay later publishes them to Kafka.
-- So an event exists if and only if its change was committed: no lost
-- events, no events for rolled-back changes.
CREATE TABLE outbox_events (
    id               UUID         PRIMARY KEY,              -- = eventId in the Kafka message
    sequence_number  BIGINT       GENERATED ALWAYS AS IDENTITY,  -- publication order
    event_type       VARCHAR(40)  NOT NULL,
    event_version    INTEGER      NOT NULL,
    topic            VARCHAR(100) NOT NULL,
    message_key      VARCHAR(100) NOT NULL,                 -- Kafka key: same key = same partition = ordered
    aggregate_type   VARCHAR(32)  NOT NULL,
    aggregate_id     VARCHAR(64)  NOT NULL,
    payload          JSONB        NOT NULL,                 -- the full event envelope
    created_at       TIMESTAMPTZ  NOT NULL,
    published_at     TIMESTAMPTZ,
    attempts         INTEGER      NOT NULL DEFAULT 0,
    next_attempt_at  TIMESTAMPTZ  NOT NULL,
    last_error       VARCHAR(500),
    CONSTRAINT uq_outbox_sequence  UNIQUE (sequence_number),
    CONSTRAINT ck_outbox_version   CHECK (event_version > 0),
    CONSTRAINT ck_outbox_attempts  CHECK (attempts >= 0)
);

-- The relay only ever reads unpublished events, oldest first.
CREATE INDEX ix_outbox_pending ON outbox_events (sequence_number) WHERE published_at IS NULL;
CREATE INDEX ix_outbox_published ON outbox_events (published_at) WHERE published_at IS NOT NULL;

-- ------------------------------------------------------------------ consumer de-duplication
-- Kafka delivers AT LEAST once: after a crash or a retry the same event can
-- arrive again. A consumer records each event id here in the same transaction
-- as its effect; a second delivery finds the row and is skipped.
CREATE TABLE processed_events (
    consumer     VARCHAR(64) NOT NULL,
    event_id     UUID        NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (consumer, event_id)
);

-- ------------------------------------------------------------------ notifications
CREATE TABLE notifications (
    id          UUID         PRIMARY KEY,
    account_id  UUID         NOT NULL REFERENCES accounts (id),
    event_id    UUID         NOT NULL,          -- the event that caused it
    type        VARCHAR(32)  NOT NULL,
    title       VARCHAR(120) NOT NULL,
    message     VARCHAR(500) NOT NULL,
    order_id    UUID,
    symbol      VARCHAR(20),
    created_at  TIMESTAMPTZ  NOT NULL,
    read_at     TIMESTAMPTZ,
    CONSTRAINT uq_notifications_event UNIQUE (event_id),  -- second line of defence against duplicates
    CONSTRAINT ck_notifications_type  CHECK (type IN ('ORDER_FILLED', 'ORDER_PARTIALLY_FILLED',
                                                      'ORDER_CANCELLED', 'ORDER_REJECTED'))
);

CREATE INDEX ix_notifications_account ON notifications (account_id, created_at DESC);
