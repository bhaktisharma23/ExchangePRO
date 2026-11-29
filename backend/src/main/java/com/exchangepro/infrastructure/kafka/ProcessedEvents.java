package com.exchangepro.infrastructure.kafka;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * De-duplication for idempotent consumers.
 *
 * <p>Kafka delivers at least once, so a consumer may receive the same event twice (after a retry, a rebalance or
 * a restart before the offset was committed). The consumer calls {@link #firstTime} in the SAME database
 * transaction as its own changes:
 * <ul>
 *   <li>first delivery: the row is inserted, the consumer applies its change, both commit together;</li>
 *   <li>any later delivery: the row already exists, {@code firstTime} returns false, the consumer does nothing.</li>
 * </ul>
 * If the consumer's transaction fails, the marker rolls back with it, so a retry is processed normally.
 */
@Component
public class ProcessedEvents {

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public ProcessedEvents(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** @return true if this consumer has never processed {@code eventId} (and records that it now has) */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean firstTime(String consumer, UUID eventId) {
        int inserted = jdbc.update("insert into processed_events (consumer, event_id, processed_at) values (?, ?, ?) "
                + "on conflict do nothing", consumer, eventId, Timestamp.from(Instant.now(clock)));
        return inserted == 1;
    }
}
