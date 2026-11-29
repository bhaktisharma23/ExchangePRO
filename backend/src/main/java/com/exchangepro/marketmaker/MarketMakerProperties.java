package com.exchangepro.marketmaker;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Simulated liquidity provider settings.
 *
 * @param enabled             create the market maker and quote automatically
 * @param cash                virtual cash it starts with (funds its BUY quotes)
 * @param inventoryValue      value of shares it starts with per instrument, at the simulator's reference price
 * @param quoteValue          approximate value of each quote (quantity = quoteValue / price, in whole lots)
 * @param levels              quotes per side (level 0 at the simulated bid/ask, the next ones further away)
 * @param levelSpacingBps     distance between levels in basis points (1 bps = 0.01 %)
 * @param requoteThresholdBps a quote is replaced only when it is further than this from its target price,
 *                            so quotes are not cancelled and re-placed on every tiny price move
 * @param refreshInterval     how often quotes are checked
 * @param initialDelay        wait before the first refresh, so the simulator has produced prices
 */
@Validated
@ConfigurationProperties(prefix = "exchangepro.market-maker")
public record MarketMakerProperties(
        boolean enabled,
        @NotNull @Positive BigDecimal cash,
        @NotNull @Positive BigDecimal inventoryValue,
        @NotNull @Positive BigDecimal quoteValue,
        @Min(1) @Max(5) int levels,
        @Min(1) @Max(500) int levelSpacingBps,
        @Min(0) @Max(500) int requoteThresholdBps,
        @NotNull Duration refreshInterval,
        @NotNull Duration initialDelay) {}
