package com.exchangepro.marketmaker;

import static org.assertj.core.api.Assertions.assertThat;

import com.exchangepro.marketdata.Quote;
import com.exchangepro.matching.InstrumentRules;
import com.exchangepro.orderbook.Side;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Quote placement arithmetic of the simulated market maker. */
class MarketMakerServiceTest {

    private static final InstrumentRules RULES =
            new InstrumentRules("X", new BigDecimal("0.05"), 1, 1_000_000, new BigDecimal("10000000"));

    private static MarketMakerProperties props(int levels) {
        return new MarketMakerProperties(true, new BigDecimal("1000000"), new BigDecimal("100000"),
                new BigDecimal("20000"), levels, 10, 10, Duration.ofSeconds(15), Duration.ofSeconds(1));
    }

    private static Quote quote(String bid, String ask) {
        BigDecimal mid = new BigDecimal(bid).add(new BigDecimal(ask)).divide(BigDecimal.TWO);
        return new Quote("X", "X Ltd", mid, BigDecimal.ZERO, BigDecimal.ZERO, mid, mid, mid, mid,
                new BigDecimal(bid), new BigDecimal(ask), 100, 100, 0, Instant.EPOCH);
    }

    private static MarketMakerService service(int levels) {
        return new MarketMakerService(props(levels), null, null, null, null, null, null, null, null,
                new org.springframework.transaction.support.AbstractPlatformTransactionManager() {
                    @Override protected Object doGetTransaction() { return new Object(); }
                    @Override protected void doBegin(Object t, org.springframework.transaction.TransactionDefinition d) {}
                    @Override protected void doCommit(org.springframework.transaction.support.DefaultTransactionStatus s) {}
                    @Override protected void doRollback(org.springframework.transaction.support.DefaultTransactionStatus s) {}
                });
    }

    @Test
    void quotesBidsBelowAndAsksAboveOnTheTickInWholeLots() {
        List<MarketMakerService.Target> targets = service(2).targets(quote("1000.02", "1000.53"), RULES);

        assertThat(targets).hasSize(4);
        var bids = targets.stream().filter(t -> t.side() == Side.BUY).toList();
        var asks = targets.stream().filter(t -> t.side() == Side.SELL).toList();
        assertThat(bids.get(0).price()).isEqualByComparingTo("1000.00");   // floor to tick
        assertThat(asks.get(0).price()).isEqualByComparingTo("1000.55");   // ceiling to tick
        assertThat(bids.get(1).price()).isEqualByComparingTo("999.00");    // 0.10 % further away, floored
        assertThat(asks.get(1).price()).isEqualByComparingTo("1001.55");
        assertThat(bids.get(0).quantity()).isEqualTo(20);                  // 20,000 / 1000
        assertThat(targets).allSatisfy(t ->
                assertThat(t.price().remainder(RULES.tickSize()).signum()).isZero());
        assertThat(bids.stream().map(MarketMakerService.Target::price).max(BigDecimal::compareTo).orElseThrow())
                .isLessThan(asks.stream().map(MarketMakerService.Target::price).min(BigDecimal::compareTo).orElseThrow());
    }

    @Test
    void neverQuotesACrossedOrLockedMarketEvenForAZeroSpread() {
        var targets = service(1).targets(quote("100.00", "100.00"), RULES);
        BigDecimal bid = targets.stream().filter(t -> t.side() == Side.BUY).findFirst().orElseThrow().price();
        BigDecimal ask = targets.stream().filter(t -> t.side() == Side.SELL).findFirst().orElseThrow().price();
        assertThat(ask).isGreaterThan(bid);
    }

    @Test
    void lotAndTickHelpers() {
        assertThat(MarketMakerService.wholeLots(new BigDecimal("1000"), new BigDecimal("3"), 1)).isEqualTo(333);
        assertThat(MarketMakerService.wholeLots(new BigDecimal("1000"), new BigDecimal("3"), 50)).isEqualTo(300);
        assertThat(MarketMakerService.wholeLots(new BigDecimal("10"), new BigDecimal("3000"), 1)).isEqualTo(1);
        assertThat(MarketMakerService.toTick(new BigDecimal("101.07"), new BigDecimal("0.05"), RoundingMode.FLOOR))
                .isEqualByComparingTo("101.05");
        assertThat(MarketMakerService.toTick(new BigDecimal("101.07"), new BigDecimal("0.05"), RoundingMode.CEILING))
                .isEqualByComparingTo("101.10");
    }
}
