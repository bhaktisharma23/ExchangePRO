package com.exchangepro.matching;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Outcome of submitting one order.
 *
 * <p>Quantity is always conserved: {@code quantity = filledQuantity + restingQuantity + cancelledQuantity}
 * (all zero except the original quantity for a rejected order).
 *
 * @param status          the order's status after processing (OPEN/PARTIALLY_FILLED orders now rest in the book)
 * @param restingQuantity quantity left in the book
 * @param averagePrice    volume-weighted fill price, null if nothing filled
 * @param rejectReason    set only when status is REJECTED
 * @param events          every event produced, in sequence order (taker and maker events, trades)
 */
public record MatchResult(UUID orderId, OrderStatus status, long quantity, long filledQuantity,
                          long restingQuantity, long cancelledQuantity, BigDecimal averagePrice,
                          RejectReason rejectReason, List<Trade> trades, List<EngineEvent> events) {}
