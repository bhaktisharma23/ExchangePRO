package com.exchangepro.orderbook;

import com.exchangepro.common.money.Money;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * An order inside the matching engine (the incoming "taker" order, and later possibly a resting "maker" order).
 *
 * <p>Mutable, but only ever touched by the single thread that owns its instrument's order book, so no
 * synchronisation is needed. Quantities are whole shares ({@code long}); prices are exact decimals.
 */
public final class BookOrder {

    private final UUID orderId;
    private final UUID ownerId;
    private final Side side;
    /** Limit price; null for market orders (which never rest in the book). */
    private final BigDecimal price;
    private final long quantity;
    /** Arrival sequence within the instrument: lower = earlier = higher time priority. */
    private final long sequence;
    private final Instant acceptedAt;
    private long filledQuantity;
    private BigDecimal filledNotional = BigDecimal.ZERO;

    public BookOrder(UUID orderId, UUID ownerId, Side side, BigDecimal price, long quantity, long sequence,
                     Instant acceptedAt) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive");
        }
        this.orderId = orderId;
        this.ownerId = ownerId;
        this.side = side;
        this.price = price == null ? null : Money.normalize(price);
        this.quantity = quantity;
        this.sequence = sequence;
        this.acceptedAt = acceptedAt;
    }

    /**
     * Re-creates a resting order from persisted state (book recovery after a restart). Keeps its original
     * sequence, so it keeps its original time priority.
     */
    public static BookOrder restored(UUID orderId, UUID ownerId, Side side, BigDecimal price, long quantity,
                                     long filledQuantity, BigDecimal filledNotional, long sequence,
                                     Instant acceptedAt) {
        if (price == null) {
            throw new IllegalArgumentException("Only limit orders can be restored into the book");
        }
        if (filledQuantity < 0 || filledQuantity >= quantity) {
            throw new IllegalArgumentException("A resting order must have open quantity");
        }
        BookOrder order = new BookOrder(orderId, ownerId, side, price, quantity, sequence, acceptedAt);
        order.filledQuantity = filledQuantity;
        order.filledNotional = filledNotional == null ? BigDecimal.ZERO : filledNotional;
        return order;
    }

    /** Records an execution of {@code qty} shares at {@code tradePrice}. */
    void fill(long qty, BigDecimal tradePrice) {
        if (qty <= 0 || qty > remainingQuantity()) {
            throw new IllegalArgumentException("Invalid fill " + qty + " for remaining " + remainingQuantity());
        }
        filledQuantity += qty;
        filledNotional = filledNotional.add(tradePrice.multiply(BigDecimal.valueOf(qty)));
    }

    /** Public entry point for filling the incoming (taker) order, which is not in the book. */
    public void fillAsTaker(long qty, BigDecimal tradePrice) {
        fill(qty, tradePrice);
    }

    public long remainingQuantity() {
        return quantity - filledQuantity;
    }

    public boolean isFilled() {
        return filledQuantity == quantity;
    }

    /** Volume-weighted average execution price, or null if nothing is filled yet. */
    public BigDecimal averagePrice() {
        return filledQuantity == 0 ? null
                : filledNotional.divide(BigDecimal.valueOf(filledQuantity), Money.SCALE, Money.ROUNDING);
    }

    public UUID orderId() { return orderId; }
    public UUID ownerId() { return ownerId; }
    public Side side() { return side; }
    public BigDecimal price() { return price; }
    public long quantity() { return quantity; }
    public long filledQuantity() { return filledQuantity; }
    public long sequence() { return sequence; }
    public Instant acceptedAt() { return acceptedAt; }
}
