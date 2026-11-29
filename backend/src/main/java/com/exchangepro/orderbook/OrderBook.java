package com.exchangepro.orderbook;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Limit order book for ONE instrument.
 *
 * <h2>Data structures</h2>
 * <ul>
 *   <li>{@code bids}: TreeMap sorted by price DESCENDING, so {@code firstEntry()} is the best (highest) bid.</li>
 *   <li>{@code asks}: TreeMap sorted by price ASCENDING, so {@code firstEntry()} is the best (lowest) ask.</li>
 *   <li>Each map value is a {@link PriceLevel}: a FIFO of orders at that price.</li>
 *   <li>{@code index}: order id to order, for O(1) cancel lookups.</li>
 * </ul>
 * Complexity, with P = number of distinct price levels on a side (small in practice): best price O(log P),
 * insert O(log P), cancel O(log P), filling the head order O(1) amortised.
 *
 * <p>BigDecimal keys are compared with {@code compareTo}, so 100.0 and 100.0000 are the same level.
 *
 * <p><b>Not thread-safe by design.</b> Each book is owned by exactly one engine thread (single-writer model),
 * which is what makes the lock-free implementation correct.
 */
public final class OrderBook {

    private final String symbol;
    private final NavigableMap<BigDecimal, PriceLevel> bids = new TreeMap<>(Collections.reverseOrder());
    private final NavigableMap<BigDecimal, PriceLevel> asks = new TreeMap<>();
    private final Map<UUID, BookOrder> index = new HashMap<>();

    public OrderBook(String symbol) {
        this.symbol = symbol;
    }

    public String symbol() {
        return symbol;
    }

    /** Adds a resting LIMIT order at the back of its price level (lowest time priority at that price). */
    public void add(BookOrder order) {
        if (order.price() == null) {
            throw new IllegalArgumentException("Only priced (limit) orders can rest in the book");
        }
        if (index.putIfAbsent(order.orderId(), order) != null) {
            throw new IllegalArgumentException("Order already in book: " + order.orderId());
        }
        sideOf(order.side()).computeIfAbsent(order.price(), PriceLevel::new).add(order);
    }

    /** Removes a resting order (cancellation). */
    public Optional<BookOrder> remove(UUID orderId) {
        BookOrder order = index.remove(orderId);
        if (order == null) {
            return Optional.empty();
        }
        NavigableMap<BigDecimal, PriceLevel> side = sideOf(order.side());
        PriceLevel level = side.get(order.price());
        level.remove(orderId);
        if (level.isEmpty()) {
            side.remove(order.price());
        }
        return Optional.of(order);
    }

    public Optional<BookOrder> find(UUID orderId) {
        return Optional.ofNullable(index.get(orderId));
    }

    /** The order with the highest priority on {@code side} (best price, then earliest), or null. */
    public BookOrder peekBest(Side side) {
        Map.Entry<BigDecimal, PriceLevel> best = sideOf(side).firstEntry();
        return best == null ? null : best.getValue().head();
    }

    /**
     * Executes {@code qty} against a resting order that must currently be the best on its side.
     * Fully filled orders leave the book; empty price levels are removed.
     */
    public void fillBest(BookOrder maker, long qty) {
        NavigableMap<BigDecimal, PriceLevel> side = sideOf(maker.side());
        PriceLevel level = side.firstEntry().getValue();
        if (level.head() != maker) {
            throw new IllegalStateException("Only the best order can be filled");
        }
        maker.fill(qty, maker.price());
        level.reduce(qty);
        if (maker.isFilled()) {
            level.remove(maker.orderId());
            index.remove(maker.orderId());
            if (level.isEmpty()) {
                side.pollFirstEntry();
            }
        }
    }

    /**
     * Resting orders on one side in matching priority (best price first, then oldest first). Lazy and
     * read-only: used to preview an order's executions without changing the book.
     */
    public Iterable<BookOrder> inPriorityOrder(Side side) {
        return () -> sideOf(side).values().stream().flatMap(PriceLevel::orders).iterator();
    }

    public boolean isEmpty() {
        return index.isEmpty();
    }

    public BigDecimal bestBid() {
        return bids.isEmpty() ? null : bids.firstKey();
    }

    public BigDecimal bestAsk() {
        return asks.isEmpty() ? null : asks.firstKey();
    }

    /** True if the best bid is at or above the best ask. A correct engine never leaves the book crossed. */
    public boolean isCrossed() {
        BigDecimal bid = bestBid();
        BigDecimal ask = bestAsk();
        return bid != null && ask != null && bid.compareTo(ask) >= 0;
    }

    public int orderCount() {
        return index.size();
    }

    /** Total resting quantity on one side (used by tests and invariants). */
    public long totalQuantity(Side side) {
        return sideOf(side).values().stream().mapToLong(PriceLevel::totalQuantity).sum();
    }

    public BookSnapshot snapshot(int depth, long sequence) {
        BigDecimal bid = bestBid();
        BigDecimal ask = bestAsk();
        return new BookSnapshot(symbol, sequence, bid, ask, bid != null && ask != null ? ask.subtract(bid) : null,
                levels(bids, depth), levels(asks, depth));
    }

    private static List<BookSnapshot.Level> levels(NavigableMap<BigDecimal, PriceLevel> side, int depth) {
        List<BookSnapshot.Level> result = new ArrayList<>(Math.min(depth, side.size()));
        for (PriceLevel level : side.values()) {
            if (result.size() >= depth) {
                break;
            }
            result.add(new BookSnapshot.Level(level.price(), level.totalQuantity(), level.orderCount()));
        }
        return result;
    }

    private NavigableMap<BigDecimal, PriceLevel> sideOf(Side side) {
        return side == Side.BUY ? bids : asks;
    }
}
