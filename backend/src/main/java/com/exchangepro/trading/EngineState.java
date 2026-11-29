package com.exchangepro.trading;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;

/** Last engine sequence of an instrument, committed together with the orders and trades it produced. */
@Entity
@Table(name = "matching_engine_state")
class EngineState {

    @Id
    @Column(length = 20)
    private String symbol;

    @Column(name = "last_sequence", nullable = false)
    private long lastSequence;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected EngineState() {
        // for JPA
    }

    EngineState(String symbol) {
        this.symbol = symbol;
    }

    void update(long sequence, Instant now) {
        if (sequence < lastSequence) {
            throw new IllegalStateException("Engine sequence of " + symbol + " went backwards");
        }
        this.lastSequence = sequence;
        this.updatedAt = now;
    }

    long getLastSequence() {
        return lastSequence;
    }
}
