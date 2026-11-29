package com.exchangepro.events;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Payloads of the published events (schema version 1). Money is serialized as strings, like in the REST API.
 * These records are the CONTRACT with consumers: change them only following the rules in {@link EventType}.
 */
public final class EventPayloads {

    private EventPayloads() {}

    /**
     * All order lifecycle events. Fields that do not apply to an event type are null.
     *
     * @param filledQuantity cumulative filled quantity at the time of the event
     * @param lastQuantity   quantity of THIS execution (fill events)
     * @param lastPrice      price of THIS execution (fill events)
     * @param reason         reject reason (OrderRejected) or cancel reason (OrderCancelled)
     */
    public record OrderEvent(UUID orderId, UUID accountId, String symbol, String side, String orderType,
                             long quantity, @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal limitPrice,
                             String status, Long filledQuantity, Long remainingQuantity, Long cancelledQuantity,
                             Long lastQuantity, @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal lastPrice,
                             @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal averagePrice,
                             String reason, Long engineSequence) {}

    public record TradeEvent(UUID tradeId, String symbol,
                             @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal price, long quantity,
                             UUID buyOrderId, UUID buyAccountId, UUID sellOrderId, UUID sellAccountId,
                             String takerSide, long engineSequence, Instant executedAt) {}

    /** The account's balances AFTER the change. {@code referenceId}: the order that caused it. */
    public record BalanceEvent(UUID accountId,
                               @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal availableBalance,
                               @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal reservedBalance,
                               @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal totalBalance,
                               String cause, UUID referenceId) {}

    /** A SIMULATED price (never presented as a real exchange price). */
    public record PriceEvent(String symbol, @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal lastPrice,
                             @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal bid,
                             @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal ask,
                             @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal changePercent,
                             long volume, String source, Instant timestamp) {}
}
