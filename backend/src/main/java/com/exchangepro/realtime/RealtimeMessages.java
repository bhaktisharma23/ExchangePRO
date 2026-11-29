package com.exchangepro.realtime;

import com.exchangepro.events.EventPayloads.OrderEvent;
import com.exchangepro.trading.MarketDepthService.OrderBookResponse;
import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Messages pushed to browsers. Each has a {@code type} and a {@code version} so clients can ignore what they do
 * not understand instead of misreading it (same rule as the Kafka events).
 */
public final class RealtimeMessages {

    public static final int VERSION = 1;

    private RealtimeMessages() {}

    /** {@code /user/queue/orders}: one of the user's orders changed. {@code event} = OrderFilled, ... */
    public record OrderUpdate(String type, int version, String event, Instant occurredAt, OrderEvent order) {
        static OrderUpdate of(String event, Instant at, OrderEvent order) {
            return new OrderUpdate("ORDER", VERSION, event, at, order);
        }
    }

    /** {@code /user/queue/balance}: the user's cash after a change. */
    public record BalanceUpdate(String type, int version, Instant occurredAt,
                                @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal availableBalance,
                                @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal reservedBalance,
                                @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal totalBalance) {}

    /**
     * {@code /user/queue/trades}: one of the user's orders executed.
     *
     * @param liquidity MAKER = the user's order was resting in the book; TAKER = it was the incoming order
     */
    public record Fill(String type, int version, UUID tradeId, UUID orderId, String symbol, String side,
                       @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal price, long quantity,
                       String liquidity, Instant executedAt) {}

    /** {@code /topic/market/trades/{symbol}}: an anonymous execution (no orders, no accounts). */
    public record MarketTrade(String type, int version, UUID tradeId, String symbol,
                              @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal price, long quantity,
                              String takerSide, Instant executedAt) {}

    /** {@code /topic/market/orderbook/{symbol}}: the current aggregated book. */
    public record OrderBookUpdate(String type, int version, OrderBookResponse book) {}
}
