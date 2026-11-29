package com.exchangepro.matching;

import static com.exchangepro.matching.EngineTestSupport.limit;
import static com.exchangepro.matching.EngineTestSupport.market;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.exchangepro.orderbook.Side;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Phase 5 engine additions: preview, restore, and rebuild-after-failure in the service. */
class MatchingEngineRecoveryTest {

    private static final UUID A = UUID.randomUUID();
    private static final UUID B = UUID.randomUUID();
    private static final UUID C = UUID.randomUUID();

    private MatchingEngineService service;

    @AfterEach
    void stop() {
        if (service != null) {
            service.stop();
        }
    }

    // ------------------------------------------------------------------ preview

    @Test
    void previewPredictsExactlyTheTradesThatSubmitProducesWithoutChangingTheBook() {
        MatchingEngine engine = EngineTestSupport.engine();
        engine.submit(limit(A, Side.SELL, 5, "100.00"));
        engine.submit(limit(B, Side.SELL, 5, "100.05"));
        engine.submit(limit(C, Side.SELL, 5, "101.00"));
        OrderRequest buy = limit(A, Side.BUY, 8, "100.50");

        List<PreviewFill> preview = engine.preview(buy);
        assertThat(engine.openOrderCount()).isEqualTo(3); // unchanged
        MatchResult result = engine.submit(buy);

        assertThat(preview).extracting(PreviewFill::makerOwnerId, PreviewFill::quantity)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(A, 5L), org.assertj.core.groups.Tuple.tuple(B, 3L));
        assertThat(result.trades()).extracting(Trade::makerOrderId)
                .containsExactlyElementsOf(preview.stream().map(PreviewFill::makerOrderId).toList());
        assertThat(preview.stream().map(PreviewFill::notional).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo("800.15"); // 5 x 100 + 3 x 100.05
    }

    @Test
    void marketPreviewWalksTheWholeSideAndInvalidRequestsPreviewNothing() {
        MatchingEngine engine = EngineTestSupport.engine();
        engine.submit(limit(A, Side.BUY, 5, "99.00"));
        engine.submit(limit(B, Side.BUY, 5, "98.00"));
        assertThat(engine.preview(market(C, Side.SELL, 7))).extracting(PreviewFill::price)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("99"), new BigDecimal("98"));
        assertThat(engine.preview(limit(C, Side.SELL, 7, "99.03"))).isEmpty(); // off tick: would be rejected
    }

    // ------------------------------------------------------------------ restore

    @Test
    void restoredBookKeepsTimePriorityAndContinuesTheSequence() {
        MatchingEngine engine = EngineTestSupport.engine();
        UUID older = UUID.randomUUID();
        UUID newer = UUID.randomUUID();
        Instant t = EngineTestSupport.CLOCK.instant();
        // Passed in the "wrong" order: the engine must sort by sequence.
        engine.restore(List.of(
                new RestingOrder(newer, B, Side.SELL, new BigDecimal("100"), 10, 0, BigDecimal.ZERO, 7, t),
                new RestingOrder(older, A, Side.SELL, new BigDecimal("100"), 10, 4, new BigDecimal("400"), 3, t)),
                9);
        assertThat(engine.lastSequence()).isEqualTo(9);

        MatchResult buy = engine.submit(limit(C, Side.BUY, 8, "100"));
        assertThat(buy.trades()).extracting(Trade::makerOrderId, Trade::quantity)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(older, 6L), // its remaining 6 first
                        org.assertj.core.groups.Tuple.tuple(newer, 2L));
        assertThat(buy.events().getFirst().sequence()).isEqualTo(10);
    }

    @Test
    void restoreRefusesANonEmptyEngine() {
        MatchingEngine engine = EngineTestSupport.engine();
        engine.submit(limit(A, Side.SELL, 1, "100"));
        assertThatThrownBy(() -> engine.restore(List.of(), 0)).isInstanceOf(IllegalStateException.class);
    }

    // ------------------------------------------------------------------ service recovery

    /** A BookLoader backed by a map, standing in for the database. */
    private static final class FakeStorage implements BookLoader {
        final Map<String, RestoredBook> books = new ConcurrentHashMap<>();
        final AtomicInteger loads = new AtomicInteger();
        volatile boolean broken;

        @Override
        public RestoredBook load(String symbol) {
            loads.incrementAndGet();
            if (broken) {
                throw new IllegalStateException("database down");
            }
            return books.getOrDefault(symbol, RestoredBook.EMPTY);
        }
    }

    private MatchingEngineService startService(FakeStorage storage) {
        service = new MatchingEngineService(() -> List.of(EngineTestSupport.rules("TEST")),
                new MatchingProperties(2, 100, 1_000_000, new BigDecimal("10000000")), EngineTestSupport.CLOCK,
                UUID::randomUUID, List.of(), storage);
        service.start();
        return service;
    }

    @Test
    void startUpLoadsEveryBookFromStorage() throws Exception {
        FakeStorage storage = new FakeStorage();
        UUID resting = UUID.randomUUID();
        storage.books.put("TEST", new BookLoader.RestoredBook(List.of(new RestingOrder(resting, A, Side.SELL,
                new BigDecimal("50"), 3, 0, BigDecimal.ZERO, 1, EngineTestSupport.CLOCK.instant())), 1));
        startService(storage);

        MatchResult buy = service.submit(limit(B, Side.BUY, 3, "50")).get(5, TimeUnit.SECONDS);
        assertThat(buy.status()).isEqualTo(OrderStatus.FILLED);
        assertThat(buy.trades().getFirst().makerOrderId()).isEqualTo(resting);
    }

    @Test
    void aFailedTaskThrowsAwayItsInMemoryChangesByRebuildingFromStorage() throws Exception {
        FakeStorage storage = new FakeStorage();
        startService(storage);
        int loadsAfterStart = storage.loads.get();

        // The task changes the book, then fails (like a database transaction that rolls back).
        var failed = service.run("TEST", engine -> {
            engine.submit(limit(A, Side.SELL, 5, "100"));
            throw new IllegalStateException("simulated commit failure");
        });
        assertThatThrownBy(() -> failed.get(5, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                .hasRootCauseMessage("simulated commit failure");

        assertThat(storage.loads.get()).isEqualTo(loadsAfterStart + 1);
        // The uncommitted SELL is gone: a market BUY finds nothing.
        assertThat(service.submit(market(B, Side.BUY, 5)).get(5, TimeUnit.SECONDS).rejectReason())
                .isEqualTo(RejectReason.NO_LIQUIDITY);
    }

    @Test
    void ifTheRebuildAlsoFailsTheInstrumentIsHaltedInsteadOfTradingOnAWrongBook() {
        FakeStorage storage = new FakeStorage();
        startService(storage);
        storage.broken = true;

        var failed = service.run("TEST", engine -> {
            throw new IllegalStateException("boom");
        });
        assertThatThrownBy(() -> failed.get(5, TimeUnit.SECONDS)).hasRootCauseMessage("boom");
        assertThatThrownBy(() -> service.submit(limit(A, Side.BUY, 1, "1")).get(5, TimeUnit.SECONDS))
                .hasCauseInstanceOf(InstrumentHaltedException.class);
    }
}
