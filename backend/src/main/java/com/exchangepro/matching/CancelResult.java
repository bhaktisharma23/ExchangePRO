package com.exchangepro.matching;

import java.util.List;
import java.util.UUID;

/**
 * @param cancelled         true if the order was removed from the book
 * @param rejectReason      ORDER_NOT_FOUND (unknown, already filled or already cancelled) or NOT_ORDER_OWNER
 * @param cancelledQuantity quantity that was still open and is now cancelled
 */
public record CancelResult(UUID orderId, boolean cancelled, RejectReason rejectReason, long cancelledQuantity,
                           List<EngineEvent> events) {}
