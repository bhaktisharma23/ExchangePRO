package com.exchangepro.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import com.exchangepro.assistant.TradeInsight.Point;
import com.exchangepro.assistant.TradeInsightRules.Facts;
import com.exchangepro.assistant.TradeInsightRules.Personal;
import com.exchangepro.assistant.TradeInsightRules.Result;
import com.exchangepro.matching.OrderType;
import com.exchangepro.orderbook.Side;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class TradeInsightRulesTest {

    private static BigDecimal d(String v) {
        return v == null ? null : new BigDecimal(v);
    }

    /** Neutral statistics (no trend, mid-range, normal volatility, small drawdown, a year of history). */
    private static PriceStatistics stats(String vsSma50, String rangePos, String vol, String drawdown, int days) {
        return new PriceStatistics(days, d("100.00"), d("1.00"), d("2.00"), d("3.00"), d("99.00"), d("98.00"),
                d(vsSma50), d(vol), d(drawdown), d("120.00"), d("80.00"), d(rangePos), d("50.00"));
    }

    private static PriceStatistics neutral() {
        return stats("0.50", "50.00", "25.00", "10.00", 365);
    }

    /** 1,00,000 cash, nothing held. */
    private static Personal cashOnly() {
        return new Personal(d("100000"), d("100000"), 0, 0, null, BigDecimal.ZERO);
    }

    private static Facts buy(OrderType type, long qty, String limit, PriceStatistics s, Personal p) {
        return new Facts("TCS", Side.BUY, type, qty, d(limit), d("99.95"), d("100.00"), d("0.50"), s, p);
    }

    private static Facts sell(long qty, String limit, PriceStatistics s, Personal p) {
        return new Facts("TCS", Side.SELL, OrderType.LIMIT, qty, d(limit), d("99.95"), d("100.00"), d("0.50"), s, p);
    }

    private static List<String> codes(List<Point> points) {
        return points.stream().map(Point::code).toList();
    }

    @Test
    void marketOrderIsFastButHasNoPriceGuaranteeAndIsValuedAtTheBestAsk() {
        Result r = TradeInsightRules.evaluate(buy(OrderType.MARKET, 10, null, neutral(), cashOnly()));
        assertThat(r.price()).isEqualByComparingTo("100.00");
        assertThat(r.orderValue()).isEqualByComparingTo("1000.00");
        assertThat(codes(r.pros())).contains("MARKET_FAST");
        assertThat(codes(r.cons())).contains("MARKET_PRICE_NOT_GUARANTEED");
    }

    @Test
    void limitOrdersAreJudgedAgainstTheBestOppositePrice() {
        Result marketable = TradeInsightRules.evaluate(buy(OrderType.LIMIT, 1, "100.50", neutral(), cashOnly()));
        assertThat(codes(marketable.pros())).contains("LIMIT_LIKELY_FILL").doesNotContain("LIMIT_PRICE_CONTROL");

        Result near = TradeInsightRules.evaluate(buy(OrderType.LIMIT, 1, "99.50", neutral(), cashOnly()));
        assertThat(codes(near.pros())).contains("LIMIT_PRICE_CONTROL");
        assertThat(codes(near.cons())).doesNotContain("LIMIT_MAY_NOT_FILL"); // 0.5 % below the ask

        Result far = TradeInsightRules.evaluate(buy(OrderType.LIMIT, 1, "95.00", neutral(), cashOnly()));
        assertThat(codes(far.cons())).contains("LIMIT_MAY_NOT_FILL");
        assertThat(far.cons().stream().filter(p -> p.code().equals("LIMIT_MAY_NOT_FILL")).findFirst().orElseThrow()
                .detail()).contains("5.00% below the best ask");

        Result sellFar = TradeInsightRules.evaluate(sell(1, "105.00", neutral(),
                new Personal(d("0"), d("1000"), 10, 10, d("90"), d("1000"))));
        assertThat(codes(sellFar.cons())).contains("LIMIT_MAY_NOT_FILL");
    }

    @Test
    void buyingMoreThanTheAvailableCashIsFlaggedInsteadOfSizingPoints() {
        Result r = TradeInsightRules.evaluate(buy(OrderType.LIMIT, 2000, "100.00", neutral(), cashOnly()));
        assertThat(codes(r.cons())).contains("NOT_ENOUGH_CASH").doesNotContain("LARGE_SHARE_OF_CASH");
        assertThat(codes(r.pros())).doesNotContain("SMALL_POSITION", "DIVERSIFICATION");
    }

    @Test
    void positionSizeAndConcentrationAreMeasuredAgainstTheUsersOwnAccount() {
        Result large = TradeInsightRules.evaluate(buy(OrderType.LIMIT, 600, "100.00", neutral(), cashOnly()));
        assertThat(codes(large.cons())).contains("LARGE_SHARE_OF_CASH", "CONCENTRATION"); // 60 % of cash and equity

        Result small = TradeInsightRules.evaluate(buy(OrderType.LIMIT, 100, "100.00", neutral(), cashOnly()));
        assertThat(codes(small.pros())).contains("SMALL_POSITION", "DIVERSIFICATION"); // 10 %, a new stock

        // Already holding 20 % in it: another 10 % makes 30 %.
        Personal holder = new Personal(d("80000"), d("100000"), 200, 200, d("100"), d("20000"));
        Result more = TradeInsightRules.evaluate(buy(OrderType.LIMIT, 100, "100.00", neutral(), holder));
        assertThat(codes(more.cons())).contains("CONCENTRATION");
        assertThat(codes(more.pros())).doesNotContain("DIVERSIFICATION");
    }

    @Test
    void sellingShowsTheProfitOrLossAgainstTheAveragePrice() {
        Personal holder = new Personal(d("0"), d("10000"), 100, 100, d("90.00"), d("10000"));
        Result profit = TradeInsightRules.evaluate(sell(40, "100.00", neutral(), holder));
        Point locks = profit.pros().stream().filter(p -> p.code().equals("LOCKS_IN_PROFIT")).findFirst().orElseThrow();
        assertThat(locks.detail()).contains("₹400.00").contains("11.11%");
        assertThat(codes(profit.pros())).contains("PARTIAL_SALE");

        Personal loser = new Personal(d("0"), d("10000"), 100, 100, d("125.00"), d("10000"));
        Result loss = TradeInsightRules.evaluate(sell(100, "100.00", neutral(), loser));
        Point realizes = loss.cons().stream().filter(p -> p.code().equals("REALIZES_LOSS")).findFirst().orElseThrow();
        assertThat(realizes.detail()).contains("₹2,500.00").contains("20.00%");
        assertThat(codes(loss.cons())).contains("SELLS_EVERYTHING");
    }

    @Test
    void sellingMoreThanTheAvailableSharesIsFlagged() {
        Personal holder = new Personal(d("0"), d("1000"), 10, 4, d("90.00"), d("1000")); // 6 reserved by orders
        Result r = TradeInsightRules.evaluate(sell(5, "100.00", neutral(), holder));
        assertThat(codes(r.cons())).contains("NOT_ENOUGH_SHARES").doesNotContain("SELLS_EVERYTHING");
    }

    @Test
    void trendAndRangeArePresentedFromTheSideOfTheOrder() {
        PriceStatistics upNearHigh = stats("8.00", "92.00", "25.00", "10.00", 365);
        Result b = TradeInsightRules.evaluate(buy(OrderType.LIMIT, 1, "100.00", upNearHigh, cashOnly()));
        assertThat(codes(b.pros())).contains("TREND_UP");
        assertThat(codes(b.cons())).contains("NEAR_HIGH");

        Personal holder = new Personal(d("0"), d("1000"), 10, 10, d("100.00"), d("1000"));
        Result s = TradeInsightRules.evaluate(sell(5, "100.00", upNearHigh, holder));
        assertThat(codes(s.cons())).contains("SELLING_IN_UPTREND");
        assertThat(codes(s.pros())).contains("SELL_NEAR_HIGH");

        PriceStatistics downNearLow = stats("-6.00", "10.00", "25.00", "10.00", 365);
        Result b2 = TradeInsightRules.evaluate(buy(OrderType.LIMIT, 1, "100.00", downNearLow, cashOnly()));
        assertThat(codes(b2.cons())).contains("TREND_DOWN");
        assertThat(codes(b2.pros())).contains("NEAR_LOW");
        Result s2 = TradeInsightRules.evaluate(sell(5, "100.00", downNearLow, holder));
        assertThat(codes(s2.pros())).contains("SELLING_IN_DOWNTREND");
        assertThat(codes(s2.cons())).contains("SELL_NEAR_LOW");

        Result flat = TradeInsightRules.evaluate(buy(OrderType.LIMIT, 1, "100.00", neutral(), cashOnly()));
        assertThat(codes(flat.pros())).doesNotContain("TREND_UP", "NEAR_LOW");
        assertThat(codes(flat.cons())).doesNotContain("TREND_DOWN", "NEAR_HIGH");
    }

    @Test
    void riskPointsCoverVolatilityAndPastFalls() {
        PriceStatistics wild = stats("0.00", "50.00", "48.00", "31.00", 365);
        Result r = TradeInsightRules.evaluate(buy(OrderType.LIMIT, 1, "100.00", wild, cashOnly()));
        assertThat(codes(r.cons())).contains("HIGH_VOLATILITY", "BIG_DRAWDOWN");

        PriceStatistics calm = stats("0.00", "50.00", "12.00", "5.00", 365);
        Result c = TradeInsightRules.evaluate(buy(OrderType.LIMIT, 1, "100.00", calm, cashOnly()));
        assertThat(codes(c.pros())).contains("LOW_VOLATILITY");
        assertThat(codes(c.cons())).doesNotContain("HIGH_VOLATILITY", "BIG_DRAWDOWN");
    }

    @Test
    void chasingAJumpAndPanicSellingAfterAFallAreFlagged() {
        Facts chase = new Facts("TCS", Side.BUY, OrderType.LIMIT, 1, d("100.00"), d("99.95"), d("100.00"),
                d("4.20"), neutral(), cashOnly());
        assertThat(codes(TradeInsightRules.evaluate(chase).cons())).contains("CHASING");

        Personal holder = new Personal(d("0"), d("1000"), 10, 10, d("100.00"), d("1000"));
        Facts panic = new Facts("TCS", Side.SELL, OrderType.LIMIT, 1, d("100.00"), d("99.95"), d("100.00"),
                d("-5.10"), neutral(), holder);
        assertThat(codes(TradeInsightRules.evaluate(panic).cons())).contains("PANIC_SELLING");
    }

    @Test
    void aWideSpreadAndShortHistoryAreFlagged() {
        Facts wide = new Facts("TCS", Side.BUY, OrderType.LIMIT, 1, d("100.00"), d("98.00"), d("100.00"),
                d("0.00"), stats("0.00", "50.00", "25.00", "10.00", 20), cashOnly());
        Result r = TradeInsightRules.evaluate(wide);
        assertThat(codes(r.cons())).contains("WIDE_SPREAD", "SHORT_HISTORY");
        assertThat(codes(r.pros())).doesNotContain("NEAR_LOW").as("range points need enough history");
    }

    @Test
    void usersWithoutATradingAccountGetOnlyMarketPoints() {
        Result r = TradeInsightRules.evaluate(buy(OrderType.LIMIT, 1_000_000, "100.00", neutral(), null));
        assertThat(codes(r.cons())).doesNotContain("NOT_ENOUGH_CASH", "LARGE_SHARE_OF_CASH", "CONCENTRATION");
        assertThat(codes(r.pros())).doesNotContain("SMALL_POSITION", "DIVERSIFICATION");
    }

    @Test
    void amountsAreFormattedTheIndianWay() {
        assertThat(TradeInsightRules.inr(d("1234567.891"))).isEqualTo("₹12,34,567.89");
        assertThat(TradeInsightRules.inr(d("100000"))).isEqualTo("₹1,00,000.00");
        assertThat(TradeInsightRules.inr(d("999"))).isEqualTo("₹999.00");
        assertThat(TradeInsightRules.inr(d("-1500"))).isEqualTo("-₹1,500.00");
        assertThat(TradeInsightRules.pct(d("12.345"))).isEqualTo("12.34%");
    }
}
