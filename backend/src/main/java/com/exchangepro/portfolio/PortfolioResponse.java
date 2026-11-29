package com.exchangepro.portfolio;

import com.exchangepro.marketdata.MarketDataSource;
import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Portfolio valued at the latest market price. Prices come from the market-data source named in
 * {@code priceSource} (SIMULATED in simulation mode); values are never presented as real exchange prices.
 *
 * <p>Holdings values (market value, unrealized P&amp;L, equity) are absent when no price is available yet.
 */
public record PortfolioResponse(
        String currency,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal availableCash,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal reservedCash,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal investedCost,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal marketValue,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal unrealizedPnl,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal realizedPnl,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal totalEquity,
        MarketDataSource priceSource,
        Instant pricesAsOf,
        List<Holding> holdings) {

    /**
     * @param quantity          shares held, including {@code reservedQuantity} locked by open SELL orders
     * @param averagePrice      average purchase price of the shares held
     * @param costBasis         total cost of the shares held
     * @param lastPrice         latest (simulated) price
     * @param unrealizedPnl     marketValue - costBasis: profit/loss if sold now
     * @param realizedPnl       profit/loss already locked in by past sales
     */
    public record Holding(String symbol, long quantity, long reservedQuantity, long availableQuantity,
                          @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal averagePrice,
                          @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal costBasis,
                          @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal lastPrice,
                          @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal marketValue,
                          @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal unrealizedPnl,
                          @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal unrealizedPnlPercent,
                          @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal realizedPnl) {}
}
