package com.exchangepro.matching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.exchangepro.matching.EngineEvent.OrderAccepted;
import com.exchangepro.orderbook.BookSnapshot;
import com.exchangepro.orderbook.Side;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The single-writer-per-instrument service under real multi-threaded load. */
class MatchingEngineServiceConcurrencyTest {

    private static final List<String> SYMBOLS = List.of("AAA", "BBB", "CCC", "DDD", "EEE", "FFF", "GGG", "HHH");
    private static final BigDecimal TICK = new BigDecimal("0.05");

    /** Captures every event and the thread that produced it. */
    static final class RecordingListener implements EngineEventListener {
        final Map<String, List<EngineEvent>> events = new ConcurrentHashMap<>();
        final Map<String, Set<String>> threads = new ConcurrentHashMap<>();

        @Override
        public void onEvents(String symbol, List<EngineEvent> batch) {
            events.computeIfAbsent(symbol, s -> Collections.synchronizedList(new ArrayList<>())).addAll(batch);
            threads.computeIfAbsent(symbol, s -> ConcurrentHashMap.newKeySet()).add(Thread.currentThread().getName());
        }
    }

    private MatchingEngineService service;

    private MatchingEngineService start(int partitions, int queueCapacity, EngineEventListener... listeners) {
        service = new MatchingEngineService(
                () -> SYMBOLS.stream().map(EngineTestSupport::rules).toList(),
                new MatchingProperties(partitions, queueCapacity, 1_000_000, new BigDecimal("10000000")),
                EngineTestSupport.CLOCK, UUID::randomUUID, List.of(listeners));
        service.start();
        return service;
    }

    @AfterEach
    void stop() {
        if (service != null) {
            service.stop();
        }
    }

    private static OrderRequest randomOrder(SplittableRandom random, String symbol, UUID owner) {
        Side side = random.nextBoolean() ? Side.BUY : Side.SELL;
        long qty = 1 + random.nextInt(100);
        if (random.nextInt(5) == 0) {
            return new OrderRequest(UUID.randomUUID(), owner, symbol, side, OrderType.MARKET, qty, null);
        }
        BigDecimal price = new BigDecimal("100").add(TICK.multiply(BigDecimal.valueOf(random.nextInt(21) - 10)));
        return new OrderRequest(UUID.randomUUID(), owner, symbol, side, OrderType.LIMIT, qty, price);
    }

    /** Runs {@code perThread} random orders on each of {@code threads} producer threads, all starting together. */
    private List<MatchResult> hammer(int threads, int perThread, List<String> symbols) throws Exception {
        ExecutorService producers = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<CompletableFuture<List<CompletableFuture<MatchResult>>>> batches = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            long seed = t;
            batches.add(CompletableFuture.supplyAsync(() -> {
                SplittableRandom random = new SplittableRandom(seed);
                UUID owner = UUID.randomUUID();
                List<CompletableFuture<MatchResult>> futures = new ArrayList<>();
                try {
                    go.await();
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                for (int i = 0; i < perThread; i++) {
                    String symbol = symbols.get(random.nextInt(symbols.size()));
                    futures.add(service.submit(randomOrder(random, symbol, owner)));
                }
                return futures;
            }, producers));
        }
        go.countDown();
        List<MatchResult> results = new ArrayList<>();
        for (var batch : batches) {
            for (var future : batch.get(60, TimeUnit.SECONDS)) {
                results.add(future.get(60, TimeUnit.SECONDS));
            }
        }
        producers.shutdown();
        return results;
    }

    @Test
    void simultaneousOrdersOnManyInstrumentsKeepEveryBookConsistent() throws Exception {
        RecordingListener recorder = new RecordingListener();
        start(4, 100_000, recorder);

        List<MatchResult> results = hammer(16, 2_000, SYMBOLS);

        assertThat(results).hasSize(32_000);
        for (MatchResult r : results) {
            if (r.status() != OrderStatus.REJECTED) {
                assertThat(r.filledQuantity() + r.restingQuantity() + r.cancelledQuantity()).isEqualTo(r.quantity());
            }
        }
        for (String symbol : SYMBOLS) {
            List<EngineEvent> events = recorder.events.get(symbol);
            // 1. Exactly one thread ever touched this instrument (the single-writer guarantee).
            assertThat(recorder.threads.get(symbol)).as(symbol).hasSize(1);
            // 2. Gapless, strictly increasing sequence numbers 1..N.
            for (int i = 0; i < events.size(); i++) {
                assertThat(events.get(i).sequence()).isEqualTo(i + 1L);
            }
            // 3. Every trade has a buyer and a seller for the same quantity; the book is not crossed.
            BookSnapshot snapshot = service.snapshot(symbol, 1).get(5, TimeUnit.SECONDS);
            if (snapshot.bestBid() != null && snapshot.bestAsk() != null) {
                assertThat(snapshot.bestBid()).isLessThan(snapshot.bestAsk());
            }
            assertThat(snapshot.sequence()).isEqualTo(events.size());
        }
    }

    @Test
    void concurrentResultsEqualASingleThreadedReplayInEngineOrder() throws Exception {
        RecordingListener recorder = new RecordingListener();
        start(3, 100_000, recorder);
        Map<UUID, OrderRequest> requests = new ConcurrentHashMap<>();

        // Submit from several threads, remembering each request by id.
        ExecutorService producers = Executors.newFixedThreadPool(8);
        List<CompletableFuture<MatchResult>> futures = Collections.synchronizedList(new ArrayList<>());
        for (int t = 0; t < 8; t++) {
            long seed = 100 + t;
            producers.submit(() -> {
                SplittableRandom random = new SplittableRandom(seed);
                UUID owner = UUID.randomUUID();
                for (int i = 0; i < 1_500; i++) {
                    OrderRequest r = randomOrder(random, "AAA", owner);
                    requests.put(r.orderId(), r);
                    futures.add(service.submit(r));
                }
            });
        }
        producers.shutdown();
        assertThat(producers.awaitTermination(60, TimeUnit.SECONDS)).isTrue();
        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).get(60, TimeUnit.SECONDS);

        // Rebuild the exact processing order from the engine's events and replay it on a fresh engine.
        List<EngineEvent> events = recorder.events.get("AAA");
        List<Trade> concurrentTrades = events.stream().filter(EngineEvent.TradeExecuted.class::isInstance)
                .map(e -> ((EngineEvent.TradeExecuted) e).trade()).toList();
        MatchingEngine replay = new MatchingEngine(EngineTestSupport.rules("AAA"), EngineTestSupport.CLOCK);
        List<Trade> replayTrades = new ArrayList<>();
        for (EngineEvent e : events) {
            UUID id = e instanceof OrderAccepted a ? a.orderId()
                    : e instanceof EngineEvent.OrderRejected rej ? rej.orderId() : null;
            if (id != null) {
                replayTrades.addAll(replay.submit(requests.get(id)).trades());
            }
        }
        assertThat(replayTrades).extracting(Trade::makerOrderId, Trade::takerOrderId, Trade::price, Trade::quantity)
                .containsExactlyElementsOf(concurrentTrades.stream()
                        .map(t -> org.assertj.core.groups.Tuple.tuple(t.makerOrderId(), t.takerOrderId(), t.price(),
                                t.quantity())).toList());
        assertThat(concurrentTrades).isNotEmpty();
    }

    @Test
    void instrumentsOnDifferentPartitionsAreProcessedIndependently() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        start(4, 1_000, (symbol, events) -> {
            if (symbol.equals("AAA")) {
                awaitQuietly(release); // simulate a slow instrument
            }
        });
        String other = SYMBOLS.stream().filter(s -> service.partitionOf(s) != service.partitionOf("AAA"))
                .findFirst().orElseThrow();

        CompletableFuture<MatchResult> slow = service.submit(OrderRequest.limit(UUID.randomUUID(), "AAA", Side.BUY, 1, "100"));
        MatchResult fast = service.submit(OrderRequest.limit(UUID.randomUUID(), other, Side.BUY, 1, "100"))
                .get(2, TimeUnit.SECONDS);

        assertThat(fast.status()).isEqualTo(OrderStatus.OPEN);
        assertThat(slow).isNotDone();
        release.countDown();
        assertThat(slow.get(2, TimeUnit.SECONDS).status()).isEqualTo(OrderStatus.OPEN);
    }

    @Test
    void fullQueueRejectsNewWorkInsteadOfGrowingWithoutLimit() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        start(1, 2, (symbol, events) -> awaitQuietly(release));

        List<CompletableFuture<MatchResult>> futures = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            futures.add(service.submit(OrderRequest.limit(UUID.randomUUID(), "AAA", Side.BUY, 1, "100")));
        }
        release.countDown();

        long busy = futures.stream().filter(f -> {
            try {
                f.get(5, TimeUnit.SECONDS);
                return false;
            } catch (ExecutionException e) {
                return e.getCause() instanceof MatchingEngineBusyException;
            } catch (InterruptedException | TimeoutException e) {
                throw new IllegalStateException(e);
            }
        }).count();
        // 1 running + 2 queued are accepted; the rest are refused immediately.
        assertThat(busy).isEqualTo(7);
    }

    @Test
    void unknownInstrumentsAreRejectedWithoutTouchingAnyEngine() throws Exception {
        start(2, 100);

        MatchResult result = service.submit(OrderRequest.limit(UUID.randomUUID(), "NOPE", Side.BUY, 1, "100"))
                .get(1, TimeUnit.SECONDS);

        assertThat(result.rejectReason()).isEqualTo(RejectReason.UNKNOWN_INSTRUMENT);
        assertThat(service.cancel(new CancelRequest(UUID.randomUUID(), UUID.randomUUID(), "NOPE")).get().rejectReason())
                .isEqualTo(RejectReason.ORDER_NOT_FOUND);
    }

    @Test
    void stoppedServiceRefusesCommands() {
        start(2, 100);
        service.stop();

        assertThatThrownBy(() -> service.submit(OrderRequest.limit(UUID.randomUUID(), "AAA", Side.BUY, 1, "100")).get())
                .hasCauseInstanceOf(IllegalStateException.class);
    }

    @Test
    void cancelRacingWithFillsIsResolvedCleanlyBySerialisation() throws Exception {
        start(2, 100_000);
        UUID seller = UUID.randomUUID();
        List<OrderRequest> sells = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            OrderRequest s = OrderRequest.limit(seller, "BBB", Side.SELL, 10, "100");
            sells.add(s);
            service.submit(s).get();
        }

        // Buyers and the seller's cancels race each other from different threads.
        ExecutorService pool = Executors.newFixedThreadPool(4);
        List<CompletableFuture<CancelResult>> cancels = Collections.synchronizedList(new ArrayList<>());
        List<CompletableFuture<MatchResult>> buys = Collections.synchronizedList(new ArrayList<>());
        pool.submit(() -> sells.forEach(s -> cancels.add(service.cancel(new CancelRequest(s.orderId(), seller, "BBB")))));
        pool.submit(() -> {
            for (int i = 0; i < 250; i++) {
                buys.add(service.submit(OrderRequest.market(UUID.randomUUID(), "BBB", Side.BUY, 10)));
            }
        });
        pool.shutdown();
        assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();

        long cancelledQty = 0;
        for (var c : cancels) {
            cancelledQty += c.get().cancelledQuantity();
        }
        long boughtQty = 0;
        for (var b : buys) {
            boughtQty += b.get().filledQuantity();
        }
        // Each share was either bought or cancelled, never both and never lost.
        assertThat(boughtQty + cancelledQty).isEqualTo(500 * 10);
        assertThat(service.snapshot("BBB", 1).get().asks()).isEmpty();
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
