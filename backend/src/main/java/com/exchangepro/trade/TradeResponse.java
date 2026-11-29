package com.exchangepro.trade;

import com.exchangepro.common.money.Money;
import com.exchangepro.orderbook.Side;
import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One of the current user's executions, seen from their side. The counterparty is never revealed.
 *
 * @param liquidity MAKER if the user's order was resting in the book, TAKER if it was the incoming order
 * @param value     price x quantity
 */
public record TradeResponse(UUID tradeId, UUID orderId, String symbol, Side side,
                            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal price, long quantity,
                            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal value, Liquidity liquidity,
                            Instant executedAt) {

    public enum Liquidity { MAKER, TAKER }

    static TradeResponse from(TradeRecordRepository.FillRow row) {
        BigDecimal price = Money.normalize(row.getPrice());
        return new TradeResponse(row.getTradeId(), row.getOrderId(), row.getSymbol(), Side.valueOf(row.getSide()),
                price, row.getQuantity(), Money.normalize(price.multiply(BigDecimal.valueOf(row.getQuantity()))),
                row.getTaker() ? Liquidity.TAKER : Liquidity.MAKER, row.getExecutedAt());
    }
}
