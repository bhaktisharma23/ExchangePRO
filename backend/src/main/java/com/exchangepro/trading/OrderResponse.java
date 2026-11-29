package com.exchangepro.trading;

import com.exchangepro.matching.OrderStatus;
import com.exchangepro.matching.OrderType;
import com.exchangepro.matching.RejectReason;
import com.exchangepro.orderbook.Side;
import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * An order as the owner sees it. {@code quantity = filledQuantity + openQuantity + cancelledQuantity}.
 *
 * @param openQuantity   still resting in the book
 * @param averagePrice   volume-weighted price of the fills, absent when nothing filled
 * @param reservedAmount cash still reserved by this BUY order
 */
public record OrderResponse(UUID orderId, String symbol, Side side, OrderType type, long quantity,
                            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal limitPrice,
                            OrderStatus status, long filledQuantity, long openQuantity, long cancelledQuantity,
                            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal averagePrice,
                            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal reservedAmount,
                            RejectReason rejectReason, Instant createdAt, Instant updatedAt) {

    static OrderResponse from(TradingOrder o) {
        return new OrderResponse(o.getId(), o.getSymbol(), o.getSide(), o.getType(), o.getQuantity(),
                o.getLimitPrice(), o.getStatus(), o.getFilledQuantity(), o.openQuantity(), o.getCancelledQuantity(),
                o.averagePrice(), o.getReservedAmount(), o.getRejectReason(), o.getCreatedAt(), o.getUpdatedAt());
    }
}
