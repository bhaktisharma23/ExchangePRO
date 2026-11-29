package com.exchangepro.matching;

import com.exchangepro.common.money.Money;
import com.exchangepro.matching.EngineEvent.OrderAccepted;
import com.exchangepro.matching.EngineEvent.OrderCancelled;
import com.exchangepro.matching.EngineEvent.OrderFilled;
import com.exchangepro.matching.EngineEvent.OrderPartiallyFilled;
import com.exchangepro.matching.EngineEvent.OrderRejected;
import com.exchangepro.matching.EngineEvent.TradeExecuted;
import com.exchangepro.orderbook.BookOrder;
import com.exchangepro.orderbook.BookSnapshot;
import com.exchangepro.orderbook.OrderBook;
import com.exchangepro.orderbook.Side;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Price-time priority matching engine for ONE instrument.
 *
 * <h2>Matching rules</h2>
 * <ol>
 *   <li>A BUY matches the lowest-priced SELL first; a SELL matches the highest-priced BUY first (price priority).</li>
 *   <li>At the same price, the order that arrived first trades first (time priority). "First" is decided by the
 *       engine's sequence number, not by wall-clock time, so ties are impossible.</li>
 *   <li>A LIMIT order only trades at its limit or better: a BUY at or below its limit, a SELL at or above it.</li>
 *   <li>Every trade executes at the RESTING order's price.</li>
 *   <li>Orders fill partially when the opposite order is smaller; matching continues across orders and price
 *       levels until the incoming order is filled or no longer crosses the book.</li>
 *   <li>An unfilled LIMIT remainder rests in the book. An unfilled MARKET remainder is cancelled; a MARKET order
 *       that finds no liquidity at all is rejected.</li>
 * </ol>
 *
 * <h2>Threading</h2>
 * Deliberately NOT thread-safe. Exactly one thread may call it (see {@link MatchingEngineService}, which gives
 * each instrument a single owner thread). In exchange the code needs no locks, and its behaviour is fully
 * deterministic: the same sequence of requests always produces the same trades.
 */
public final class MatchingEngine {

    /** How many recently seen order ids are remembered to reject duplicate submissions. */
    static final int DUPLICATE_WINDOW = 100_000;

    private final InstrumentRules rules;
    private final OrderBook book;
    private final Clock clock;
    private final Supplier<UUID> tradeIds;
    private long sequence;
    private final Map<UUID, Boolean> recentOrderIds = new LinkedHashMap<>(1024, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<UUID, Boolean> eldest) {
            return size() > DUPLICATE_WINDOW;
        }
    };

    public MatchingEngine(InstrumentRules rules, Clock clock, Supplier<UUID> tradeIds) {
        this.rules = rules;
        this.book = new OrderBook(rules.symbol());
        this.clock = clock;
        this.tradeIds = tradeIds;
    }

    public MatchingEngine(InstrumentRules rules, Clock clock) {
        this(rules, clock, UUID::randomUUID);
    }

    public String symbol() {
        return rules.symbol();
    }

    // ------------------------------------------------------------------ submit

    public MatchResult submit(OrderRequest request) {
        Instant now = Instant.now(clock);
        List<EngineEvent> events = new ArrayList<>();

        Optional<OrderValidator.Violation> violation = OrderValidator.validate(request, rules);
        if (violation.isEmpty() && request.orderId() != null && recentOrderIds.containsKey(request.orderId())) {
            violation = Optional.of(new OrderValidator.Violation(RejectReason.DUPLICATE_ORDER_ID,
                    "Order id already used: " + request.orderId()));
        }
        if (violation.isPresent()) {
            return reject(request, violation.get(), now, events);
        }
        recentOrderIds.put(request.orderId(), Boolean.TRUE);

        Side side = request.side();
        if (request.type() == OrderType.MARKET && book.peekBest(side.opposite()) == null) {
            return reject(request, new OrderValidator.Violation(RejectReason.NO_LIQUIDITY,
                    "No opposite orders to trade against"), now, events);
        }

        BookOrder taker = new BookOrder(request.orderId(), request.ownerId(), side, request.limitPrice(),
                request.quantity(), nextSequence(), now);
        events.add(new OrderAccepted(taker.sequence(), symbol(), now, taker.orderId(), taker.ownerId(), side,
                request.type(), taker.price(), taker.quantity()));

        List<Trade> trades = match(taker, now, events);

        long resting = 0;
        long cancelled = 0;
        OrderStatus status;
        if (taker.isFilled()) {
            status = OrderStatus.FILLED;
        } else if (request.type() == OrderType.LIMIT) {
            book.add(taker);
            resting = taker.remainingQuantity();
            status = taker.filledQuantity() > 0 ? OrderStatus.PARTIALLY_FILLED : OrderStatus.OPEN;
        } else {
            // Market orders never rest: cancel whatever could not be filled.
            cancelled = taker.remainingQuantity();
            events.add(new OrderCancelled(nextSequence(), symbol(), now, taker.orderId(), taker.ownerId(),
                    cancelled, taker.filledQuantity(), CancelReason.INSUFFICIENT_LIQUIDITY));
            status = OrderStatus.CANCELLED;
        }
        return new MatchResult(taker.orderId(), status, taker.quantity(), taker.filledQuantity(), resting, cancelled,
                taker.averagePrice(), null, List.copyOf(trades), List.copyOf(events));
    }

    /** The core loop: trade the incoming order against the best opposite orders while prices cross. */
    private List<Trade> match(BookOrder taker, Instant now, List<EngineEvent> events) {
        List<Trade> trades = new ArrayList<>();
        Side makerSide = taker.side().opposite();
        while (!taker.isFilled()) {
            BookOrder maker = book.peekBest(makerSide);
            if (maker == null || !crosses(taker, maker.price())) {
                break;
            }
            long qty = Math.min(taker.remainingQuantity(), maker.remainingQuantity());
            BigDecimal price = maker.price();

            book.fillBest(maker, qty);
            taker.fillAsTaker(qty, price);

            Trade trade = newTrade(taker, maker, price, qty, now);
            trades.add(trade);
            events.add(new TradeExecuted(trade.sequence(), symbol(), now, trade));
            events.add(fillEvent(maker, qty, price, now));
            events.add(fillEvent(taker, qty, price, now));
        }
        return trades;
    }

    /** Does the incoming order accept this resting price? Market orders accept any price. */
    private static boolean crosses(BookOrder taker, BigDecimal makerPrice) {
        return taker.price() == null || crosses(taker.side(), taker.price(), makerPrice);
    }

    private static boolean crosses(Side takerSide, BigDecimal takerLimit, BigDecimal makerPrice) {
        int cmp = makerPrice.compareTo(takerLimit);
        return takerSide == Side.BUY ? cmp <= 0 : cmp >= 0;
    }

    private Trade newTrade(BookOrder taker, BookOrder maker, BigDecimal price, long qty, Instant now) {
        BookOrder buy = taker.side() == Side.BUY ? taker : maker;
        BookOrder sell = taker.side() == Side.SELL ? taker : maker;
        return new Trade(tradeIds.get(), symbol(), price, qty, buy.orderId(), buy.ownerId(), sell.orderId(),
                sell.ownerId(), taker.side(), nextSequence(), now);
    }

    private EngineEvent fillEvent(BookOrder order, long lastQty, BigDecimal lastPrice, Instant now) {
        if (order.isFilled()) {
            return new OrderFilled(nextSequence(), symbol(), now, order.orderId(), order.ownerId(),
                    order.filledQuantity(), lastQty, lastPrice, order.averagePrice());
        }
        return new OrderPartiallyFilled(nextSequence(), symbol(), now, order.orderId(), order.ownerId(),
                order.filledQuantity(), order.remainingQuantity(), lastQty, lastPrice, order.averagePrice());
    }

    private MatchResult reject(OrderRequest r, OrderValidator.Violation v, Instant now, List<EngineEvent> events) {
        events.add(new OrderRejected(nextSequence(), symbol(), now, r.orderId(), r.ownerId(), v.reason(),
                v.message()));
        return new MatchResult(r.orderId(), OrderStatus.REJECTED, r.quantity(), 0, 0, 0, null, v.reason(),
                List.of(), List.copyOf(events));
    }

    // ------------------------------------------------------------------ preview and recovery

    /**
     * The executions {@link #submit} would produce for this request right now, WITHOUT changing anything.
     * Because only the engine's own thread touches the book, a preview immediately followed by
     * {@code submit} on the same thread is guaranteed to match it exactly. Returns an empty list for invalid
     * requests (submit will reject them).
     */
    public List<PreviewFill> preview(OrderRequest request) {
        if (OrderValidator.validate(request, rules).isPresent()) {
            return List.of();
        }
        List<PreviewFill> fills = new ArrayList<>();
        long remaining = request.quantity();
        BigDecimal limit = request.type() == OrderType.LIMIT ? Money.normalize(request.limitPrice()) : null;
        for (BookOrder maker : book.inPriorityOrder(request.side().opposite())) {
            if (remaining == 0 || (limit != null && !crosses(request.side(), limit, maker.price()))) {
                break;
            }
            long qty = Math.min(remaining, maker.remainingQuantity());
            fills.add(new PreviewFill(maker.orderId(), maker.ownerId(), maker.price(), qty));
            remaining -= qty;
        }
        return fills;
    }

    /**
     * Loads persisted open orders into an EMPTY engine. Orders are inserted in sequence order, so they keep their
     * original time priority. New sequence numbers continue after {@code lastSequence}.
     */
    public void restore(List<RestingOrder> orders, long lastSequence) {
        if (!book.isEmpty() || sequence != 0) {
            throw new IllegalStateException("Can only restore into a fresh engine");
        }
        long maxSequence = lastSequence;
        List<RestingOrder> sorted = orders.stream()
                .sorted(java.util.Comparator.comparingLong(RestingOrder::sequence)).toList();
        for (RestingOrder o : sorted) {
            book.add(BookOrder.restored(o.orderId(), o.ownerId(), o.side(), o.limitPrice(), o.quantity(),
                    o.filledQuantity(), o.filledNotional(), o.sequence(), o.acceptedAt()));
            recentOrderIds.put(o.orderId(), Boolean.TRUE);
            maxSequence = Math.max(maxSequence, o.sequence());
        }
        sequence = maxSequence;
        if (book.isCrossed()) {
            throw new IllegalStateException("Restored book for " + symbol() + " is crossed");
        }
    }

    // ------------------------------------------------------------------ cancel

    public CancelResult cancel(CancelRequest request) {
        Optional<BookOrder> found = request.orderId() == null ? Optional.empty() : book.find(request.orderId());
        if (found.isEmpty()) {
            return new CancelResult(request.orderId(), false, RejectReason.ORDER_NOT_FOUND, 0, List.of());
        }
        BookOrder order = found.get();
        if (!order.ownerId().equals(request.ownerId())) {
            // Defence in depth: the trading API (Phase 5) only lets users cancel their own orders, and the
            // engine enforces the same rule itself.
            return new CancelResult(request.orderId(), false, RejectReason.NOT_ORDER_OWNER, 0, List.of());
        }
        book.remove(order.orderId());
        Instant now = Instant.now(clock);
        OrderCancelled event = new OrderCancelled(nextSequence(), symbol(), now, order.orderId(), order.ownerId(),
                order.remainingQuantity(), order.filledQuantity(), CancelReason.USER_REQUESTED);
        return new CancelResult(order.orderId(), true, null, order.remainingQuantity(), List.of(event));
    }

    // ------------------------------------------------------------------ queries

    public BookSnapshot snapshot(int depth) {
        return book.snapshot(depth, sequence);
    }

    public BigDecimal bestBid() {
        return book.bestBid();
    }

    public BigDecimal bestAsk() {
        return book.bestAsk();
    }

    public long lastSequence() {
        return sequence;
    }

    public InstrumentRules rules() {
        return rules;
    }

    public int openOrderCount() {
        return book.orderCount();
    }

    /** Read-only access for tests and invariant checks. */
    OrderBook book() {
        return book;
    }

    private long nextSequence() {
        return ++sequence;
    }
}
