package com.exchangepro.matching;

import static com.exchangepro.matching.EngineTestSupport.engine;
import static com.exchangepro.matching.EngineTestSupport.limit;
import static com.exchangepro.matching.EngineTestSupport.market;
import static org.assertj.core.api.Assertions.assertThat;

import com.exchangepro.matching.EngineEvent.OrderAccepted;
import com.exchangepro.matching.EngineEvent.OrderCancelled;
import com.exchangepro.matching.EngineEvent.OrderFilled;
import com.exchangepro.matching.EngineEvent.OrderPartiallyFilled;
import com.exchangepro.matching.EngineEvent.OrderRejected;
import com.exchangepro.matching.EngineEvent.TradeExecuted;
import com.exchangepro.orderbook.Side;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MatchingEngineTest {

    private final MatchingEngine engine = engine();
    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();
    private final UUID carol = UUID.randomUUID();

    private MatchResult submit(OrderRequest r) {
        MatchResult result = engine.submit(r);
        assertThat(engine.book().isCrossed()).as("book must never be crossed").isFalse();
        assertThat(result.filledQuantity() + result.restingQuantity() + result.cancelledQuantity())
                .as("quantity conservation").isEqualTo(result.status() == OrderStatus.REJECTED ? 0 : r.quantity());
        return result;
    }

    @Nested
    class PricePriority {

        @Test
        void buyMatchesLowestAskFirst() {
            submit(limit(alice, Side.SELL, 10, "101.00"));
            OrderRequest cheapest = limit(bob, Side.SELL, 10, "100.50");
            submit(cheapest);
            submit(limit(carol, Side.SELL, 10, "102.00"));

            MatchResult buy = submit(limit(UUID.randomUUID(), Side.BUY, 10, "105.00"));

            assertThat(buy.trades()).singleElement().satisfies(t -> {
                assertThat(t.sellOrderId()).isEqualTo(cheapest.orderId());
                assertThat(t.price()).isEqualByComparingTo("100.50");
            });
        }

        @Test
        void sellMatchesHighestBidFirst() {
            submit(limit(alice, Side.BUY, 10, "99.00"));
            OrderRequest highest = limit(bob, Side.BUY, 10, "99.50");
            submit(highest);

            MatchResult sell = submit(limit(carol, Side.SELL, 10, "95.00"));

            assertThat(sell.trades()).singleElement().satisfies(t -> {
                assertThat(t.buyOrderId()).isEqualTo(highest.orderId());
                assertThat(t.price()).isEqualByComparingTo("99.50");
            });
        }

        @Test
        void tradesExecuteAtTheRestingOrdersPrice() {
            submit(limit(alice, Side.SELL, 5, "100.00"));

            MatchResult buy = submit(limit(bob, Side.BUY, 5, "110.00"));

            // The buyer was willing to pay 110 but gets the resting price: price improvement.
            assertThat(buy.trades().getFirst().price()).isEqualByComparingTo("100.00");
            assertThat(buy.averagePrice()).isEqualByComparingTo("100.00");
        }
    }

    @Nested
    class TimePriority {

        @Test
        void earlierOrderAtSamePriceTradesFirst() {
            OrderRequest first = limit(alice, Side.SELL, 10, "100");
            OrderRequest second = limit(bob, Side.SELL, 10, "100");
            submit(first);
            submit(second);

            MatchResult buy = submit(limit(carol, Side.BUY, 15, "100"));

            assertThat(buy.trades()).extracting(Trade::sellOrderId).containsExactly(first.orderId(), second.orderId());
            assertThat(buy.trades()).extracting(Trade::quantity).containsExactly(10L, 5L);
            assertThat(engine.book().find(second.orderId()).orElseThrow().remainingQuantity()).isEqualTo(5);
        }

        @Test
        void partiallyFilledOrderKeepsItsPlaceInTheQueue() {
            OrderRequest first = limit(alice, Side.SELL, 10, "100");
            OrderRequest second = limit(bob, Side.SELL, 10, "100");
            submit(first);
            submit(second);
            submit(limit(carol, Side.BUY, 3, "100"));

            MatchResult next = submit(limit(carol, Side.BUY, 3, "100"));

            assertThat(next.trades().getFirst().sellOrderId()).isEqualTo(first.orderId());
        }

        @Test
        void newerBetterPriceBeatsOlderWorsePrice() {
            submit(limit(alice, Side.BUY, 10, "100"));
            OrderRequest better = limit(bob, Side.BUY, 10, "100.05");
            submit(better);

            MatchResult sell = submit(market(carol, Side.SELL, 10));

            assertThat(sell.trades().getFirst().buyOrderId()).isEqualTo(better.orderId());
        }
    }

    @Nested
    class PartialAndFullFills {

        @Test
        void fullFillOfBothOrders() {
            OrderRequest sell = limit(alice, Side.SELL, 10, "100");
            submit(sell);

            MatchResult buy = submit(limit(bob, Side.BUY, 10, "100"));

            assertThat(buy.status()).isEqualTo(OrderStatus.FILLED);
            assertThat(buy.filledQuantity()).isEqualTo(10);
            assertThat(engine.book().orderCount()).isZero();
            assertThat(buy.events()).filteredOn(OrderFilled.class::isInstance).hasSize(2);
        }

        @Test
        void incomingLimitPartiallyFillsAndRestsTheRemainder() {
            submit(limit(alice, Side.SELL, 4, "100"));

            MatchResult buy = submit(limit(bob, Side.BUY, 10, "100"));

            assertThat(buy.status()).isEqualTo(OrderStatus.PARTIALLY_FILLED);
            assertThat(buy.filledQuantity()).isEqualTo(4);
            assertThat(buy.restingQuantity()).isEqualTo(6);
            assertThat(engine.bestBid()).isEqualByComparingTo("100");
            assertThat(engine.bestAsk()).isNull();
        }

        @Test
        void restingOrderIsPartiallyFilled() {
            OrderRequest sell = limit(alice, Side.SELL, 10, "100");
            submit(sell);

            MatchResult buy = submit(limit(bob, Side.BUY, 4, "100"));

            assertThat(buy.status()).isEqualTo(OrderStatus.FILLED);
            assertThat(buy.events()).filteredOn(OrderPartiallyFilled.class::isInstance).singleElement()
                    .satisfies(e -> {
                        OrderPartiallyFilled p = (OrderPartiallyFilled) e;
                        assertThat(p.orderId()).isEqualTo(sell.orderId());
                        assertThat(p.filledQuantity()).isEqualTo(4);
                        assertThat(p.remainingQuantity()).isEqualTo(6);
                    });
        }

        @Test
        void sweepsMultipleLevelsAndComputesVolumeWeightedAveragePrice() {
            submit(limit(alice, Side.SELL, 10, "100.00"));
            submit(limit(bob, Side.SELL, 10, "100.50"));
            submit(limit(carol, Side.SELL, 10, "101.00"));

            MatchResult buy = submit(limit(UUID.randomUUID(), Side.BUY, 25, "101.00"));

            assertThat(buy.trades()).extracting(Trade::quantity).containsExactly(10L, 10L, 5L);
            // (10*100 + 10*100.5 + 5*101) / 25 = 100.40
            assertThat(buy.averagePrice()).isEqualByComparingTo("100.40");
            assertThat(engine.bestAsk()).isEqualByComparingTo("101.00");
        }

        @Test
        void limitStopsAtItsPrice() {
            submit(limit(alice, Side.SELL, 10, "100.00"));
            submit(limit(bob, Side.SELL, 10, "100.10"));

            MatchResult buy = submit(limit(carol, Side.BUY, 15, "100.05"));

            assertThat(buy.filledQuantity()).isEqualTo(10);
            assertThat(buy.restingQuantity()).isEqualTo(5);
            assertThat(engine.bestBid()).isEqualByComparingTo("100.05");
            assertThat(engine.bestAsk()).isEqualByComparingTo("100.10");
        }

        @Test
        void nonCrossingLimitRestsAsOpen() {
            submit(limit(alice, Side.SELL, 10, "101"));

            MatchResult buy = submit(limit(bob, Side.BUY, 10, "100"));

            assertThat(buy.status()).isEqualTo(OrderStatus.OPEN);
            assertThat(buy.trades()).isEmpty();
            assertThat(buy.events()).singleElement().isInstanceOf(OrderAccepted.class);
        }
    }

    @Nested
    class MarketOrders {

        @Test
        void marketOrderFillsAgainstAvailableLiquidity() {
            submit(limit(alice, Side.SELL, 5, "100"));
            submit(limit(bob, Side.SELL, 5, "120"));

            MatchResult buy = submit(market(carol, Side.BUY, 10));

            assertThat(buy.status()).isEqualTo(OrderStatus.FILLED);
            assertThat(buy.averagePrice()).isEqualByComparingTo("110");
        }

        @Test
        void insufficientLiquidityCancelsTheRemainder() {
            submit(limit(alice, Side.SELL, 4, "100"));

            MatchResult buy = submit(market(bob, Side.BUY, 10));

            assertThat(buy.status()).isEqualTo(OrderStatus.CANCELLED);
            assertThat(buy.filledQuantity()).isEqualTo(4);
            assertThat(buy.cancelledQuantity()).isEqualTo(6);
            assertThat(buy.restingQuantity()).isZero();
            assertThat(engine.book().orderCount()).isZero(); // market orders never rest
            assertThat(buy.events().getLast()).isInstanceOfSatisfying(OrderCancelled.class,
                    c -> assertThat(c.reason()).isEqualTo(CancelReason.INSUFFICIENT_LIQUIDITY));
        }

        @Test
        void marketOrderWithNoLiquidityIsRejected() {
            submit(limit(alice, Side.BUY, 10, "100")); // same side, not opposite

            MatchResult buy = submit(market(bob, Side.BUY, 10));

            assertThat(buy.status()).isEqualTo(OrderStatus.REJECTED);
            assertThat(buy.rejectReason()).isEqualTo(RejectReason.NO_LIQUIDITY);
            assertThat(engine.book().orderCount()).isEqualTo(1);
        }
    }

    @Nested
    class Cancellation {

        @Test
        void ownerCanCancelRestingOrder() {
            OrderRequest buy = limit(alice, Side.BUY, 10, "100");
            submit(buy);

            CancelResult result = engine.cancel(new CancelRequest(buy.orderId(), alice, "TEST"));

            assertThat(result.cancelled()).isTrue();
            assertThat(result.cancelledQuantity()).isEqualTo(10);
            assertThat(engine.bestBid()).isNull();
            assertThat(result.events()).singleElement().isInstanceOfSatisfying(OrderCancelled.class,
                    c -> assertThat(c.reason()).isEqualTo(CancelReason.USER_REQUESTED));
        }

        @Test
        void cancellingPartiallyFilledOrderCancelsOnlyTheRemainder() {
            OrderRequest sell = limit(alice, Side.SELL, 10, "100");
            submit(sell);
            submit(limit(bob, Side.BUY, 3, "100"));

            CancelResult result = engine.cancel(new CancelRequest(sell.orderId(), alice, "TEST"));

            assertThat(result.cancelledQuantity()).isEqualTo(7);
            assertThat(((OrderCancelled) result.events().getFirst()).filledQuantity()).isEqualTo(3);
        }

        @Test
        void cancelledOrderNoLongerMatches() {
            OrderRequest sell = limit(alice, Side.SELL, 10, "100");
            submit(sell);
            engine.cancel(new CancelRequest(sell.orderId(), alice, "TEST"));

            MatchResult buy = submit(market(bob, Side.BUY, 10));

            assertThat(buy.rejectReason()).isEqualTo(RejectReason.NO_LIQUIDITY);
        }

        @Test
        void otherUsersCannotCancel() {
            OrderRequest buy = limit(alice, Side.BUY, 10, "100");
            submit(buy);

            CancelResult result = engine.cancel(new CancelRequest(buy.orderId(), bob, "TEST"));

            assertThat(result.cancelled()).isFalse();
            assertThat(result.rejectReason()).isEqualTo(RejectReason.NOT_ORDER_OWNER);
            assertThat(engine.book().find(buy.orderId())).isPresent();
        }

        @Test
        void unknownFilledOrAlreadyCancelledOrdersCannotBeCancelled() {
            OrderRequest sell = limit(alice, Side.SELL, 10, "100");
            submit(sell);
            submit(limit(bob, Side.BUY, 10, "100"));

            assertThat(engine.cancel(new CancelRequest(sell.orderId(), alice, "TEST")).rejectReason())
                    .isEqualTo(RejectReason.ORDER_NOT_FOUND);
            assertThat(engine.cancel(new CancelRequest(UUID.randomUUID(), alice, "TEST")).rejectReason())
                    .isEqualTo(RejectReason.ORDER_NOT_FOUND);
        }
    }

    @Nested
    class Validation {

        @ParameterizedTest(name = "{0} qty={1} price={2} -> {3}")
        @CsvSource(nullValues = "null", value = {
                "LIMIT,  0,        100,     INVALID_QUANTITY",
                "LIMIT,  -5,       100,     INVALID_QUANTITY",
                "LIMIT,  2000000,  100,     QUANTITY_TOO_LARGE",
                "LIMIT,  10,       null,    PRICE_REQUIRED",
                "LIMIT,  10,       0,       INVALID_PRICE",
                "LIMIT,  10,       -1,      INVALID_PRICE",
                "LIMIT,  10,       100.03,  PRICE_NOT_ON_TICK",
                "LIMIT,  10,       20000000, PRICE_TOO_HIGH",
                "MARKET, 10,       100,     PRICE_NOT_ALLOWED",
        })
        void invalidOrdersAreRejectedSafely(OrderType type, long qty, BigDecimal price, RejectReason reason) {
            MatchResult result = submit(new OrderRequest(UUID.randomUUID(), alice, "TEST", Side.BUY, type, qty, price));

            assertThat(result.status()).isEqualTo(OrderStatus.REJECTED);
            assertThat(result.rejectReason()).isEqualTo(reason);
            assertThat(result.events()).singleElement().isInstanceOf(OrderRejected.class);
            assertThat(engine.book().orderCount()).isZero();
        }

        @Test
        void lotSizeIsEnforced() {
            MatchingEngine lots = new MatchingEngine(new InstrumentRules("LOTS", new BigDecimal("0.05"), 25, 1_000_000,
                    new BigDecimal("10000000")), EngineTestSupport.CLOCK);

            assertThat(lots.submit(OrderRequest.limit(alice, "LOTS", Side.BUY, 30, "100")).rejectReason())
                    .isEqualTo(RejectReason.QUANTITY_NOT_LOT_MULTIPLE);
            assertThat(lots.submit(OrderRequest.limit(alice, "LOTS", Side.BUY, 50, "100")).status())
                    .isEqualTo(OrderStatus.OPEN);
        }

        @Test
        void missingFieldsAndWrongInstrumentAreRejected() {
            assertThat(engine.submit(new OrderRequest(null, alice, "TEST", Side.BUY, OrderType.MARKET, 1, null))
                    .rejectReason()).isEqualTo(RejectReason.MISSING_FIELD);
            assertThat(engine.submit(new OrderRequest(UUID.randomUUID(), alice, "TEST", null, OrderType.MARKET, 1,
                    null)).rejectReason()).isEqualTo(RejectReason.MISSING_FIELD);
            assertThat(engine.submit(OrderRequest.limit(alice, "OTHER", Side.BUY, 1, "100")).rejectReason())
                    .isEqualTo(RejectReason.UNKNOWN_INSTRUMENT);
        }

        @Test
        void duplicateOrderIdIsRejectedEvenAfterTheOriginalFilled() {
            submit(limit(bob, Side.SELL, 10, "100"));
            OrderRequest buy = limit(alice, Side.BUY, 10, "100");
            assertThat(submit(buy).status()).isEqualTo(OrderStatus.FILLED);

            MatchResult again = submit(buy);

            assertThat(again.rejectReason()).isEqualTo(RejectReason.DUPLICATE_ORDER_ID);
        }
    }

    @Nested
    class EventsAndTrades {

        @Test
        void eventsAreOrderedWithGaplessSequenceNumbers() {
            submit(limit(alice, Side.SELL, 5, "100"));
            submit(limit(bob, Side.SELL, 5, "101"));
            MatchResult buy = submit(limit(carol, Side.BUY, 10, "101"));

            List<Long> sequences = buy.events().stream().map(EngineEvent::sequence).toList();
            for (int i = 1; i < sequences.size(); i++) {
                assertThat(sequences.get(i)).isEqualTo(sequences.get(i - 1) + 1);
            }
            assertThat(buy.events().getFirst()).isInstanceOf(OrderAccepted.class);
            // accepted, then per trade: TradeExecuted, maker fill, taker fill
            assertThat(buy.events()).extracting(e -> e.getClass().getSimpleName()).containsExactly(
                    "OrderAccepted",
                    "TradeExecuted", "OrderFilled", "OrderPartiallyFilled",
                    "TradeExecuted", "OrderFilled", "OrderFilled");
            assertThat(engine.lastSequence()).isEqualTo(sequences.getLast());
        }

        @Test
        void tradeRecordsBothSidesAndTheAggressor() {
            OrderRequest sell = limit(alice, Side.SELL, 5, "100");
            submit(sell);
            OrderRequest buy = limit(bob, Side.BUY, 5, "100");

            Trade trade = submit(buy).trades().getFirst();

            assertThat(trade.buyOrderId()).isEqualTo(buy.orderId());
            assertThat(trade.buyOwnerId()).isEqualTo(bob);
            assertThat(trade.sellOrderId()).isEqualTo(sell.orderId());
            assertThat(trade.sellOwnerId()).isEqualTo(alice);
            assertThat(trade.takerSide()).isEqualTo(Side.BUY);
            assertThat(trade.makerOrderId()).isEqualTo(sell.orderId());
            assertThat(trade.takerOrderId()).isEqualTo(buy.orderId());
            assertThat(trade.tradeId()).isEqualTo(new UUID(0, 1));
            assertThat(trade.symbol()).isEqualTo("TEST");
        }

        @Test
        void rejectedOrdersProduceNoTradesAndDoNotTouchTheBook() {
            submit(limit(alice, Side.SELL, 5, "100"));

            MatchResult bad = submit(new OrderRequest(UUID.randomUUID(), bob, "TEST", Side.BUY, OrderType.LIMIT, 5,
                    new BigDecimal("100.01")));

            assertThat(bad.trades()).isEmpty();
            assertThat(engine.book().totalQuantity(Side.SELL)).isEqualTo(5);
        }

        @Test
        void snapshotShowsBestPricesSpreadAndDepth() {
            submit(limit(alice, Side.BUY, 10, "99.95"));
            submit(limit(bob, Side.BUY, 5, "99.95"));
            submit(limit(carol, Side.SELL, 7, "100.10"));

            var snapshot = engine.snapshot(5);

            assertThat(snapshot.bestBid()).isEqualByComparingTo("99.95");
            assertThat(snapshot.bestAsk()).isEqualByComparingTo("100.10");
            assertThat(snapshot.spread()).isEqualByComparingTo("0.15");
            assertThat(snapshot.bids().getFirst().quantity()).isEqualTo(15);
            assertThat(snapshot.bids().getFirst().orders()).isEqualTo(2);
            assertThat(snapshot.sequence()).isEqualTo(engine.lastSequence());
        }
    }
}
