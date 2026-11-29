package com.exchangepro.matching;

import com.exchangepro.orderbook.Side;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Everything the engine does is described by events, in order. Later phases persist them (Phase 5) and publish
 * them to Kafka (Phase 6), so their names match the planned topics: OrderAccepted, OrderRejected,
 * OrderPartiallyFilled, OrderFilled, OrderCancelled, TradeExecuted.
 *
 * <p>{@code sequence} is strictly increasing per instrument with no gaps, which lets consumers detect missing or
 * duplicated events. {@link #SCHEMA_VERSION} is bumped on incompatible changes.
 */
public sealed interface EngineEvent {

    int SCHEMA_VERSION = 1;

    long sequence();

    String symbol();

    Instant timestamp();

    record OrderAccepted(long sequence, String symbol, Instant timestamp, UUID orderId, UUID ownerId, Side side,
                         OrderType type, BigDecimal limitPrice, long quantity) implements EngineEvent {}

    record OrderRejected(long sequence, String symbol, Instant timestamp, UUID orderId, UUID ownerId,
                         RejectReason reason, String message) implements EngineEvent {}

    /**
     * @param filledQuantity    cumulative filled quantity
     * @param remainingQuantity quantity still open
     * @param lastQuantity      quantity of this execution
     * @param lastPrice         price of this execution
     * @param averagePrice      volume-weighted average price of all executions so far
     */
    record OrderPartiallyFilled(long sequence, String symbol, Instant timestamp, UUID orderId, UUID ownerId,
                                long filledQuantity, long remainingQuantity, long lastQuantity,
                                BigDecimal lastPrice, BigDecimal averagePrice) implements EngineEvent {}

    record OrderFilled(long sequence, String symbol, Instant timestamp, UUID orderId, UUID ownerId,
                       long filledQuantity, long lastQuantity, BigDecimal lastPrice, BigDecimal averagePrice)
            implements EngineEvent {}

    record OrderCancelled(long sequence, String symbol, Instant timestamp, UUID orderId, UUID ownerId,
                          long cancelledQuantity, long filledQuantity, CancelReason reason) implements EngineEvent {}

    record TradeExecuted(long sequence, String symbol, Instant timestamp, Trade trade) implements EngineEvent {}
}
