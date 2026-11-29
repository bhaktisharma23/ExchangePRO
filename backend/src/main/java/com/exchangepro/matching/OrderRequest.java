package com.exchangepro.matching;

import com.exchangepro.orderbook.Side;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * A new order submitted to the engine. Values are validated by the engine ({@link OrderValidator}); this record
 * deliberately does not throw, so that bad input becomes a REJECTED result with a reason rather than a crash.
 *
 * @param orderId    unique id chosen by the caller (the trading service in Phase 5)
 * @param ownerId    the trading account that owns the order
 * @param quantity   whole shares
 * @param limitPrice required for LIMIT, must be null for MARKET
 */
public record OrderRequest(UUID orderId, UUID ownerId, String symbol, Side side, OrderType type, long quantity,
                           BigDecimal limitPrice) {

    public static OrderRequest limit(UUID ownerId, String symbol, Side side, long quantity, String price) {
        return new OrderRequest(UUID.randomUUID(), ownerId, symbol, side, OrderType.LIMIT, quantity,
                new BigDecimal(price));
    }

    public static OrderRequest market(UUID ownerId, String symbol, Side side, long quantity) {
        return new OrderRequest(UUID.randomUUID(), ownerId, symbol, side, OrderType.MARKET, quantity, null);
    }
}
