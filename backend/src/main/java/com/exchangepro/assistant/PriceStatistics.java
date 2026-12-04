package com.exchangepro.assistant;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * Descriptive statistics of an instrument's past daily prices (SIMULATED data in this application).
 *
 * <p>Everything is computed with exact {@link BigDecimal} arithmetic (square roots with 16 significant digits),
 * never with floating point. Percentages are rounded to 2 decimals. A statistic is {@code null} when there is
 * not enough history to compute it honestly.
 *
 * <p>The simulated market trades every calendar day, so "30 days" means 30 daily candles and volatility is
 * annualized with 365 days.
 *
 * @param days                    daily candles available (including today's, still forming)
 * @param lastPrice               latest price
 * @param change30dPercent        price change over the last 30 days
 * @param change90dPercent        price change over the last 90 days
 * @param change365dPercent       price change over the last 365 days
 * @param sma20                   average close of the last 20 days
 * @param sma50                   average close of the last 50 days
 * @param vsSma50Percent          how far the price is above (+) or below (-) its 50-day average
 * @param volatilityPercent       annualized standard deviation of daily returns over the last 30 days
 * @param maxDrawdownPercent      largest fall from a previous peak, over the whole history (a positive number)
 * @param high52w                 highest price of the period (up to 365 days)
 * @param low52w                  lowest price of the period
 * @param rangePositionPercent    where the price sits in that range: 0 = at the low, 100 = at the high
 * @param upDays30Percent         share of the last 30 days that closed higher than the day before
 */
public record PriceStatistics(
        int days,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal lastPrice,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal change30dPercent,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal change90dPercent,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal change365dPercent,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal sma20,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal sma50,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal vsSma50Percent,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal volatilityPercent,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal maxDrawdownPercent,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal high52w,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal low52w,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal rangePositionPercent,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal upDays30Percent) {

    static final MathContext MC = MathContext.DECIMAL64;
    static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal DAYS_PER_YEAR = BigDecimal.valueOf(365);
    /** Fewest daily returns accepted for a volatility figure. */
    static final int MIN_RETURNS_FOR_VOLATILITY = 10;

    /** One day of history: the day's close, high and low. */
    public record Day(BigDecimal close, BigDecimal high, BigDecimal low) {}

    /**
     * @param history   daily candles, OLDEST first; the last one may be today's forming candle
     * @param lastPrice the latest price (used as today's close)
     */
    public static PriceStatistics from(List<Day> history, BigDecimal lastPrice) {
        List<BigDecimal> closes = new ArrayList<>(history.stream().map(Day::close).toList());
        if (!closes.isEmpty()) {
            closes.set(closes.size() - 1, lastPrice); // today's close is the latest price
        } else {
            closes.add(lastPrice);
        }
        int n = closes.size();

        BigDecimal high = lastPrice;
        BigDecimal low = lastPrice;
        for (Day d : history) {
            high = high.max(d.high());
            low = low.min(d.low());
        }
        BigDecimal sma50 = average(closes, 50);

        return new PriceStatistics(
                history.isEmpty() ? 1 : history.size(),
                lastPrice,
                changePercent(closes, 30),
                changePercent(closes, 90),
                changePercent(closes, 365),
                scale2(average(closes, 20)),
                scale2(sma50),
                sma50 == null ? null : percent(lastPrice.subtract(sma50), sma50),
                volatility(closes, 30),
                maxDrawdown(closes),
                high,
                low,
                high.compareTo(low) == 0 ? BigDecimal.valueOf(50).setScale(2)
                        : percent(lastPrice.subtract(low), high.subtract(low)),
                upDaysPercent(closes, 30));
    }

    /** Change from the close {@code days} days ago to the latest close, or null without that much history. */
    static BigDecimal changePercent(List<BigDecimal> closes, int days) {
        int n = closes.size();
        if (n <= days) {
            return null;
        }
        BigDecimal then = closes.get(n - 1 - days);
        return percent(closes.get(n - 1).subtract(then), then);
    }

    static BigDecimal average(List<BigDecimal> closes, int days) {
        int n = closes.size();
        if (n < days) {
            return null;
        }
        BigDecimal sum = BigDecimal.ZERO;
        for (int i = n - days; i < n; i++) {
            sum = sum.add(closes.get(i));
        }
        return sum.divide(BigDecimal.valueOf(days), MC);
    }

    /** Daily simple returns of the last {@code days} days (fewer if the history is shorter). */
    static List<BigDecimal> dailyReturns(List<BigDecimal> closes, int days) {
        int n = closes.size();
        int from = Math.max(1, n - days);
        List<BigDecimal> returns = new ArrayList<>();
        for (int i = from; i < n; i++) {
            BigDecimal previous = closes.get(i - 1);
            returns.add(closes.get(i).subtract(previous).divide(previous, MC));
        }
        return returns;
    }

    /** Sample standard deviation of daily returns, annualized with sqrt(365), as a percentage. */
    static BigDecimal volatility(List<BigDecimal> closes, int days) {
        List<BigDecimal> returns = dailyReturns(closes, days);
        if (returns.size() < MIN_RETURNS_FOR_VOLATILITY) {
            return null;
        }
        BigDecimal mean = returns.stream().reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(returns.size()), MC);
        BigDecimal squares = BigDecimal.ZERO;
        for (BigDecimal r : returns) {
            BigDecimal d = r.subtract(mean);
            squares = squares.add(d.multiply(d, MC), MC);
        }
        BigDecimal variance = squares.divide(BigDecimal.valueOf(returns.size() - 1L), MC);
        BigDecimal annual = variance.sqrt(MC).multiply(DAYS_PER_YEAR.sqrt(MC), MC);
        return scale2(annual.multiply(HUNDRED));
    }

    /** Largest peak-to-trough fall of the closes, as a positive percentage (0 if prices never fell). */
    static BigDecimal maxDrawdown(List<BigDecimal> closes) {
        BigDecimal peak = closes.get(0);
        BigDecimal worst = BigDecimal.ZERO;
        for (BigDecimal c : closes) {
            peak = peak.max(c);
            BigDecimal fall = peak.subtract(c).divide(peak, MC);
            worst = worst.max(fall);
        }
        return scale2(worst.multiply(HUNDRED));
    }

    static BigDecimal upDaysPercent(List<BigDecimal> closes, int days) {
        List<BigDecimal> returns = dailyReturns(closes, days);
        if (returns.size() < MIN_RETURNS_FOR_VOLATILITY) {
            return null;
        }
        long up = returns.stream().filter(r -> r.signum() > 0).count();
        return percent(BigDecimal.valueOf(up), BigDecimal.valueOf(returns.size()));
    }

    /** part / whole * 100, rounded to 2 decimals. */
    static BigDecimal percent(BigDecimal part, BigDecimal whole) {
        return part.multiply(HUNDRED).divide(whole, 2, RoundingMode.HALF_EVEN);
    }

    static BigDecimal scale2(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_EVEN);
    }
}
