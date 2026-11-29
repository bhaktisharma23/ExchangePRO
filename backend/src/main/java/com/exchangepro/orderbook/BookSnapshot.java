package com.exchangepro.orderbook;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.util.List;

/**
 * Immutable, aggregated view of an order book (no individual orders or owners, so it is safe to publish).
 *
 * @param sequence last engine sequence number included in this snapshot
 * @param bids     best (highest) price first
 * @param asks     best (lowest) price first
 */
public record BookSnapshot(String symbol, long sequence,
                           @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal bestBid,
                           @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal bestAsk,
                           @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal spread,
                           List<Level> bids, List<Level> asks) {

    public record Level(@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal price, long quantity, int orders) {}
}
