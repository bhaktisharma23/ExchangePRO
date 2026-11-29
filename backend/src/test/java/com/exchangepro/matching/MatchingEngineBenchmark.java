package com.exchangepro.matching;

import com.exchangepro.orderbook.Side;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Throughput and latency benchmark. Not part of the normal build; run with:
 * <pre>./mvnw test -Dtest=MatchingEngineBenchmark -Dsurefire.excludedGroups=</pre>
 *
 * <p>This is a simple harness (warm-up, then measurement) rather than a JMH benchmark, so treat the numbers as
 * indicative for this machine, not as precise micro-benchmark results.
 */
@Tag("benchmark")
class MatchingEngineBenchmark {

    private static final BigDecimal TICK = new BigDecimal("0.05");
    private static final int WARMUP = 300_000;
    private static final int MEASURED = 1_000_000;

    /** Realistic mix: 75 % limit orders around the mid price, 25 % market orders. */
    private static List<OrderRequest> orders(int n, long seed, String symbol) {
        SplittableRandom random = new SplittableRandom(seed);
        UUID[] owners = {UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()};
        BigDecimal[] prices = new BigDecimal[41];
        for (int i = 0; i < prices.length; i++) {
            prices[i] = new BigDecimal("100").add(TICK.multiply(BigDecimal.valueOf(i - 20)));
        }
        List<OrderRequest> list = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            Side side = random.nextBoolean() ? Side.BUY : Side.SELL;
            long qty = 1 + random.nextInt(100);
            UUID owner = owners[random.nextInt(owners.length)];
            list.add(random.nextInt(4) == 0
                    ? new OrderRequest(UUID.randomUUID(), owner, symbol, side, OrderType.MARKET, qty, null)
                    : new OrderRequest(UUID.randomUUID(), owner, symbol, side, OrderType.LIMIT, qty,
                            prices[random.nextInt(prices.length)]));
        }
        return list;
    }

    @Test
    void singleInstrumentCoreEngine() {
        MatchingEngine warm = new MatchingEngine(EngineTestSupport.rules("TEST"), EngineTestSupport.CLOCK);
        orders(WARMUP, 1, "TEST").forEach(warm::submit);

        MatchingEngine engine = new MatchingEngine(EngineTestSupport.rules("TEST"), EngineTestSupport.CLOCK);
        List<OrderRequest> input = orders(MEASURED, 2, "TEST");
        long[] latencies = new long[MEASURED];
        long trades = 0;
        long start = System.nanoTime();
        for (int i = 0; i < MEASURED; i++) {
            long t0 = System.nanoTime();
            trades += engine.submit(input.get(i)).trades().size();
            latencies[i] = System.nanoTime() - t0;
        }
        long elapsed = System.nanoTime() - start;
        Arrays.sort(latencies);
        System.out.printf("%n=== Core engine, 1 instrument, %,d orders ===%n", MEASURED);
        System.out.printf("Throughput : %,.0f orders/s  (%,d trades, %,d orders resting at end)%n",
                MEASURED / (elapsed / 1e9), trades, engine.book().orderCount());
        System.out.printf("Latency    : p50 %.2f us | p99 %.2f us | p99.9 %.2f us | max %.2f us%n",
                pct(latencies, 50), pct(latencies, 99), pct(latencies, 99.9), latencies[MEASURED - 1] / 1e3);
    }

    @Test
    void partitionedServiceAcrossInstruments() throws Exception {
        List<String> symbols = List.of("S1", "S2", "S3", "S4", "S5", "S6", "S7", "S8");
        for (int partitions : new int[] {1, 4, 8}) {
            MatchingEngineService service = new MatchingEngineService(
                    () -> symbols.stream().map(EngineTestSupport::rules).toList(),
                    new MatchingProperties(partitions, 1_000_000, 1_000_000, new BigDecimal("10000000")),
                    EngineTestSupport.CLOCK, UUID::randomUUID, List.of());
            service.start();
            int perSymbol = 100_000;
            List<List<OrderRequest>> inputs = new ArrayList<>();
            for (int s = 0; s < symbols.size(); s++) {
                inputs.add(orders(perSymbol, s, symbols.get(s)));
            }
            // warm-up
            List<CompletableFuture<MatchResult>> warm = new ArrayList<>();
            for (OrderRequest r : orders(50_000, 99, "S1")) {
                warm.add(service.submit(r));
            }
            CompletableFuture.allOf(warm.toArray(CompletableFuture[]::new)).get(60, TimeUnit.SECONDS);

            long start = System.nanoTime();
            List<CompletableFuture<MatchResult>> futures = new ArrayList<>(perSymbol * symbols.size());
            for (int i = 0; i < perSymbol; i++) {
                for (List<OrderRequest> input : inputs) {
                    futures.add(service.submit(input.get(i)));
                }
            }
            CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).get(120, TimeUnit.SECONDS);
            long elapsed = System.nanoTime() - start;
            service.stop();
            System.out.printf("=== Service, %d instruments, %d partition(s): %,.0f orders/s (%,d orders) ===%n",
                    symbols.size(), partitions, futures.size() / (elapsed / 1e9), futures.size());
        }
    }

    private static double pct(long[] sorted, double p) {
        int index = (int) Math.min(sorted.length - 1, Math.ceil(p / 100.0 * sorted.length) - 1);
        return sorted[index] / 1e3;
    }
}
