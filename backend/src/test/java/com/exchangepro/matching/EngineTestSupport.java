package com.exchangepro.matching;

import com.exchangepro.orderbook.Side;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

final class EngineTestSupport {

    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-15T04:00:00Z"), ZoneOffset.UTC);

    static InstrumentRules rules(String symbol) {
        return new InstrumentRules(symbol, new BigDecimal("0.05"), 1, 1_000_000, new BigDecimal("10000000"));
    }

    /** Deterministic trade ids: 00000000-0000-0000-0000-000000000001, ...2, ... */
    static java.util.function.Supplier<UUID> sequentialIds() {
        AtomicLong n = new AtomicLong();
        return () -> new UUID(0, n.incrementAndGet());
    }

    static MatchingEngine engine() {
        return new MatchingEngine(rules("TEST"), CLOCK, sequentialIds());
    }

    static OrderRequest limit(UUID owner, Side side, long qty, String price) {
        return OrderRequest.limit(owner, "TEST", side, qty, price);
    }

    static OrderRequest market(UUID owner, Side side, long qty) {
        return OrderRequest.market(owner, "TEST", side, qty);
    }

    private EngineTestSupport() {}
}
