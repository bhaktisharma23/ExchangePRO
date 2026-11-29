package com.exchangepro.matching;

import static org.assertj.core.api.Assertions.assertThat;

import com.exchangepro.common.money.Money;
import com.exchangepro.orderbook.Side;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SplittableRandom;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Differential testing: the real engine (TreeMaps, FIFO levels, indexes) and a deliberately naive reference
 * engine (one list, linear scans, obviously correct) process the same random stream of orders and cancels.
 * Every trade must be identical, and invariants are checked after every single operation.
 */
class MatchingEngineFuzzTest {

    private static final BigDecimal TICK = new BigDecimal("0.05");
    private static final int OPERATIONS = 30_000;

    /** Simple, slow, obviously-correct model of price-time priority. */
    static final class ReferenceEngine {
        record Resting(UUID id, UUID owner, Side side, BigDecimal price, long seq, long[] remaining) {}
        record Fill(UUID makerId, UUID takerId, BigDecimal price, long qty) {}

        final List<Resting> book = new ArrayList<>();
        long seq;

        List<Fill> submit(OrderRequest r) {
            seq++;
            List<Fill> fills = new ArrayList<>();
            long remaining = r.quantity();
            Side opposite = r.side().opposite();
            boolean anyOpposite = book.stream().anyMatch(o -> o.side() == opposite);
            if (r.type() == OrderType.MARKET && !anyOpposite) {
                return fills; // rejected: no liquidity
            }
            Comparator<Resting> priority = r.side() == Side.BUY
                    ? Comparator.comparing(Resting::price).thenComparingLong(Resting::seq)
                    : Comparator.comparing(Resting::price, Comparator.reverseOrder()).thenComparingLong(Resting::seq);
            while (remaining > 0) {
                Optional<Resting> best = book.stream().filter(o -> o.side() == opposite).min(priority);
                if (best.isEmpty()) {
                    break;
                }
                Resting maker = best.get();
                if (r.type() == OrderType.LIMIT) {
                    int cmp = maker.price().compareTo(r.limitPrice());
                    if (r.side() == Side.BUY ? cmp > 0 : cmp < 0) {
                        break;
                    }
                }
                long qty = Math.min(remaining, maker.remaining()[0]);
                fills.add(new Fill(maker.id(), r.orderId(), maker.price(), qty));
                remaining -= qty;
                maker.remaining()[0] -= qty;
                if (maker.remaining()[0] == 0) {
                    book.remove(maker);
                }
            }
            if (remaining > 0 && r.type() == OrderType.LIMIT) {
                book.add(new Resting(r.orderId(), r.ownerId(), r.side(), Money.normalize(r.limitPrice()), seq,
                        new long[] {remaining}));
            }
            return fills;
        }

        boolean cancel(UUID id, UUID owner) {
            return book.removeIf(o -> o.id().equals(id) && o.owner().equals(owner));
        }
    }

    @ParameterizedTest(name = "seed {0}")
    @ValueSource(longs = {1, 2, 3, 42, 2026})
    void realEngineMatchesReferenceAndKeepsInvariants(long seed) {
        SplittableRandom random = new SplittableRandom(seed);
        MatchingEngine engine = EngineTestSupport.engine();
        ReferenceEngine reference = new ReferenceEngine();
        List<UUID> owners = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        Map<UUID, UUID> restingOwner = new HashMap<>();
        long submitted = 0;
        long totalTraded = 0;

        for (int op = 0; op < OPERATIONS; op++) {
            int roll = random.nextInt(100);
            if (roll < 25 && !restingOwner.isEmpty()) {
                // Cancel a random resting order; sometimes with the wrong owner.
                UUID id = restingOwner.keySet().stream().skip(random.nextInt(restingOwner.size())).findFirst().orElseThrow();
                UUID owner = random.nextInt(10) == 0 ? UUID.randomUUID() : restingOwner.get(id);
                CancelResult result = engine.cancel(new CancelRequest(id, owner, "TEST"));
                assertThat(result.cancelled()).isEqualTo(reference.cancel(id, owner));
                if (result.cancelled()) {
                    restingOwner.remove(id);
                }
                continue;
            }
            UUID owner = owners.get(random.nextInt(owners.size()));
            Side side = random.nextBoolean() ? Side.BUY : Side.SELL;
            long qty = 1 + random.nextInt(200);
            OrderRequest request = roll < 40
                    ? new OrderRequest(UUID.randomUUID(), owner, "TEST", side, OrderType.MARKET, qty, null)
                    : new OrderRequest(UUID.randomUUID(), owner, "TEST", side, OrderType.LIMIT, qty,
                            new BigDecimal("100").add(TICK.multiply(BigDecimal.valueOf(random.nextInt(41) - 20))));

            MatchResult actual = engine.submit(request);
            List<ReferenceEngine.Fill> expected = reference.submit(request);

            // Identical executions: same counterparties, prices and quantities in the same order.
            assertThat(actual.trades()).extracting(t -> new ReferenceEngine.Fill(t.makerOrderId(), t.takerOrderId(),
                    t.price(), t.quantity())).containsExactlyElementsOf(expected);

            // Invariants after every operation.
            assertThat(engine.book().isCrossed()).isFalse();
            if (actual.status() != OrderStatus.REJECTED) {
                submitted++;
                assertThat(actual.filledQuantity() + actual.restingQuantity() + actual.cancelledQuantity())
                        .isEqualTo(request.quantity());
            }
            for (Trade t : actual.trades()) {
                assertThat(t.buyOrderId()).isNotEqualTo(t.sellOrderId());
                if (request.type() == OrderType.LIMIT) {
                    // never worse than the taker's limit
                    assertThat(side == Side.BUY ? t.price().compareTo(request.limitPrice()) <= 0
                            : t.price().compareTo(request.limitPrice()) >= 0).isTrue();
                }
                totalTraded += t.quantity();
            }
            actual.trades().forEach(t -> restingOwner.remove(t.makerOrderId()));
            reference.book.stream().map(ReferenceEngine.Resting::id).filter(id -> !restingOwner.containsKey(id))
                    .forEach(id -> restingOwner.put(id, reference.book.stream().filter(o -> o.id().equals(id))
                            .findFirst().orElseThrow().owner()));
            restingOwner.keySet().retainAll(reference.book.stream().map(ReferenceEngine.Resting::id).toList());
            assertThat(engine.book().orderCount()).isEqualTo(reference.book.size());
        }

        long refBuy = reference.book.stream().filter(o -> o.side() == Side.BUY).mapToLong(o -> o.remaining()[0]).sum();
        long refSell = reference.book.stream().filter(o -> o.side() == Side.SELL).mapToLong(o -> o.remaining()[0]).sum();
        assertThat(engine.book().totalQuantity(Side.BUY)).isEqualTo(refBuy);
        assertThat(engine.book().totalQuantity(Side.SELL)).isEqualTo(refSell);
        assertThat(submitted).isPositive();
        assertThat(totalTraded).as("the random stream must actually produce trades").isPositive();
    }
}
