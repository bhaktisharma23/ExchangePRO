package com.exchangepro.orderbook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OrderBookTest {

    private final OrderBook book = new OrderBook("TEST");
    private long seq;

    private BookOrder order(Side side, String price, long qty) {
        return new BookOrder(UUID.randomUUID(), UUID.randomUUID(), side, new BigDecimal(price), qty, ++seq,
                Instant.EPOCH);
    }

    @Test
    void bestBidIsHighestAndBestAskIsLowest() {
        book.add(order(Side.BUY, "99.00", 1));
        book.add(order(Side.BUY, "100.00", 1));
        book.add(order(Side.BUY, "98.50", 1));
        book.add(order(Side.SELL, "101.00", 1));
        book.add(order(Side.SELL, "100.50", 1));

        assertThat(book.bestBid()).isEqualByComparingTo("100.00");
        assertThat(book.bestAsk()).isEqualByComparingTo("100.50");
        assertThat(book.isCrossed()).isFalse();
    }

    @Test
    void ordersAtTheSamePriceKeepArrivalOrder() {
        BookOrder first = order(Side.SELL, "100", 5);
        BookOrder second = order(Side.SELL, "100", 5);
        book.add(first);
        book.add(second);

        assertThat(book.peekBest(Side.SELL)).isSameAs(first);
        book.fillBest(first, 5);
        assertThat(book.peekBest(Side.SELL)).isSameAs(second);
    }

    @Test
    void pricesWithDifferentScalesShareOneLevel() {
        book.add(order(Side.BUY, "100.0", 3));
        book.add(order(Side.BUY, "100.0000", 4));

        BookSnapshot snapshot = book.snapshot(10, 0);
        assertThat(snapshot.bids()).hasSize(1);
        assertThat(snapshot.bids().getFirst().quantity()).isEqualTo(7);
        assertThat(snapshot.bids().getFirst().orders()).isEqualTo(2);
    }

    @Test
    void partialFillKeepsOrderAtFrontAndUpdatesLevelQuantity() {
        BookOrder maker = order(Side.SELL, "100", 10);
        book.add(maker);

        book.fillBest(maker, 4);

        assertThat(book.peekBest(Side.SELL)).isSameAs(maker);
        assertThat(maker.remainingQuantity()).isEqualTo(6);
        assertThat(book.totalQuantity(Side.SELL)).isEqualTo(6);
    }

    @Test
    void fullFillRemovesOrderAndEmptyLevel() {
        BookOrder maker = order(Side.SELL, "100", 10);
        book.add(maker);
        book.add(order(Side.SELL, "101", 1));

        book.fillBest(maker, 10);

        assertThat(book.find(maker.orderId())).isEmpty();
        assertThat(book.bestAsk()).isEqualByComparingTo("101");
        assertThat(book.orderCount()).isEqualTo(1);
    }

    @Test
    void cancelRemovesFromMiddleOfLevelAndDropsEmptyLevels() {
        BookOrder a = order(Side.BUY, "100", 1);
        BookOrder b = order(Side.BUY, "100", 2);
        BookOrder c = order(Side.BUY, "100", 3);
        book.add(a);
        book.add(b);
        book.add(c);

        assertThat(book.remove(b.orderId())).contains(b);
        assertThat(book.totalQuantity(Side.BUY)).isEqualTo(4);
        book.remove(a.orderId());
        book.remove(c.orderId());
        assertThat(book.bestBid()).isNull();
        assertThat(book.remove(UUID.randomUUID())).isEmpty();
    }

    @Test
    void depthSnapshotIsAggregatedAndLimited() {
        for (int i = 0; i < 8; i++) {
            book.add(order(Side.SELL, String.valueOf(100 + i), i + 1));
        }
        BookSnapshot snapshot = book.snapshot(3, 42);

        assertThat(snapshot.sequence()).isEqualTo(42);
        assertThat(snapshot.asks()).extracting(BookSnapshot.Level::quantity).containsExactly(1L, 2L, 3L);
        assertThat(snapshot.bids()).isEmpty();
        assertThat(snapshot.spread()).isNull();
    }

    @Test
    void rejectsInvalidUse() {
        BookOrder o = order(Side.BUY, "100", 1);
        book.add(o);
        assertThatThrownBy(() -> book.add(o)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> book.add(new BookOrder(UUID.randomUUID(), UUID.randomUUID(), Side.BUY, null, 1, 9,
                Instant.EPOCH))).isInstanceOf(IllegalArgumentException.class);
        BookOrder notBest = order(Side.BUY, "99", 1);
        book.add(notBest);
        assertThatThrownBy(() -> book.fillBest(notBest, 1)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> book.fillBest(o, 2)).isInstanceOf(IllegalArgumentException.class);
    }
}
