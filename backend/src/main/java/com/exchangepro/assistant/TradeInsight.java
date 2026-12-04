package com.exchangepro.assistant;

import com.exchangepro.marketdata.MarketDataSource;
import com.exchangepro.matching.OrderType;
import com.exchangepro.orderbook.Side;
import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * The assistant's pros and cons for one intended order, for beginners.
 *
 * <p>Every point is derived from data: the instrument's past prices (SIMULATED), the current order book and
 * quote, and the user's own cash and holdings. Nothing is predicted and there is no buy/sell recommendation.
 *
 * @param price      the price the points were evaluated at (the limit price, or the best price for a market order)
 * @param orderValue price x quantity
 * @param basis      one sentence saying what the points are based on
 */
public record TradeInsight(
        String symbol,
        Side side,
        OrderType type,
        long quantity,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal price,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal orderValue,
        List<Point> pros,
        List<Point> cons,
        PriceStatistics statistics,
        String basis,
        MarketDataSource source,
        Instant asOf,
        String disclaimer) {

    public static final String DISCLAIMER = "This assistant is not 100% accurate and is not financial advice. "
            + "It does not predict prices: it only describes past SIMULATED prices and your own account. "
            + "Past performance does not guarantee future results. Always make your own decision.";

    /**
     * One consideration.
     *
     * @param code   stable machine-readable identifier (e.g. {@code TREND_UP})
     * @param title  short headline
     * @param detail one or two sentences with the numbers and what they mean for a beginner
     */
    public record Point(String code, String title, String detail) {}
}
