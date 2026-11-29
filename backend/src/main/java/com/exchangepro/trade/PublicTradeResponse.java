package com.exchangepro.trade;

import com.exchangepro.common.money.Money;
import com.exchangepro.orderbook.Side;
import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * An execution as everyone may see it ("time and sales"): no order ids, no accounts.
 *
 * @param takerSide BUY = an incoming buy lifted an offer (usually shown green), SELL = a sell hit a bid
 */
public record PublicTradeResponse(UUID tradeId, String symbol,
                                  @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal price, long quantity,
                                  Side takerSide, Instant executedAt) {

    static PublicTradeResponse from(TradeRecord t) {
        return new PublicTradeResponse(t.getId(), t.getSymbol(), Money.normalize(t.getPrice()), t.getQuantity(),
                t.getTakerSide(), t.getExecutedAt());
    }
}
