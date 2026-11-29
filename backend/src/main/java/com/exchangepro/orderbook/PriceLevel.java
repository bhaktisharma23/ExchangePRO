package com.exchangepro.orderbook;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.UUID;

/**
 * All resting orders at one price, in arrival order (time priority).
 *
 * <p>A {@link LinkedHashMap} gives both properties we need: iteration in insertion order (FIFO) and O(1) removal
 * of an arbitrary order by id when it is cancelled. A plain queue would make cancellation O(n).
 */
final class PriceLevel {

    private final BigDecimal price;
    private final LinkedHashMap<UUID, BookOrder> orders = new LinkedHashMap<>();
    private long totalQuantity;

    PriceLevel(BigDecimal price) {
        this.price = price;
    }

    void add(BookOrder order) {
        orders.put(order.orderId(), order);
        totalQuantity += order.remainingQuantity();
    }

    BookOrder remove(UUID orderId) {
        BookOrder removed = orders.remove(orderId);
        if (removed != null) {
            totalQuantity -= removed.remainingQuantity();
        }
        return removed;
    }

    /** Oldest order at this price: the next one to trade. */
    BookOrder head() {
        return orders.isEmpty() ? null : orders.firstEntry().getValue();
    }

    /** Orders at this price, oldest first (read-only view). */
    java.util.stream.Stream<BookOrder> orders() {
        return orders.values().stream();
    }

    void reduce(long qty) {
        totalQuantity -= qty;
    }

    boolean isEmpty() {
        return orders.isEmpty();
    }

    BigDecimal price() { return price; }
    long totalQuantity() { return totalQuantity; }
    int orderCount() { return orders.size(); }
}
