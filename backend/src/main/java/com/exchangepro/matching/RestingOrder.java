package com.exchangepro.matching;

import com.exchangepro.orderbook.Side;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Persisted state of an order that is still open, used to rebuild an order book after a restart or after a
 * failed transaction (see {@link BookLoader}).
 *
 * @param sequence       the engine sequence at which the order was accepted: decides its time priority
 * @param filledNotional sum of price x quantity of its executions so far
 */
public record RestingOrder(UUID orderId, UUID ownerId, Side side, BigDecimal limitPrice, long quantity,
                           long filledQuantity, BigDecimal filledNotional, long sequence, Instant acceptedAt) {}
