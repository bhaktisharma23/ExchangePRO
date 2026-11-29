package com.exchangepro.matching;

import com.exchangepro.orderbook.Side;
import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One execution between a buy and a sell order.
 *
 * @param price     always the RESTING (maker) order's price. The incoming order may get a better price than its
 *                  limit ("price improvement"), never a worse one.
 * @param takerSide side of the incoming order that triggered the trade
 * @param sequence  engine sequence number of this trade
 */
public record Trade(UUID tradeId, String symbol,
                    @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal price, long quantity,
                    UUID buyOrderId, UUID buyOwnerId, UUID sellOrderId, UUID sellOwnerId,
                    Side takerSide, long sequence, Instant executedAt) {

    public UUID makerOrderId() {
        return takerSide == Side.BUY ? sellOrderId : buyOrderId;
    }

    public UUID takerOrderId() {
        return takerSide == Side.BUY ? buyOrderId : sellOrderId;
    }
}
