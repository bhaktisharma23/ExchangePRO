package com.exchangepro.portfolio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Average purchase price, realized P&L and share reservation. */
class PositionTest {

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    private static Position position() {
        return Position.empty(UUID.randomUUID(), "INFY");
    }

    @Test
    void averagePriceIsTheVolumeWeightedCostOfAllBuys() {
        Position p = position();
        p.buy(10, bd("100"));
        p.buy(30, bd("120"));
        // (10 x 100 + 30 x 120) / 40 = 4600 / 40 = 115
        assertThat(p.getQuantity()).isEqualTo(40);
        assertThat(p.getCostBasis()).isEqualByComparingTo("4600");
        assertThat(p.averagePrice()).isEqualByComparingTo("115");
    }

    @Test
    void sellingRealizesProfitAgainstTheAverageCostAndKeepsTheAverageOfTheRest() {
        Position p = position();
        p.buy(10, bd("100"));
        p.buy(30, bd("120")); // average 115
        p.reserve(20);
        BigDecimal pnl = p.sellReserved(20, bd("130"));
        assertThat(pnl).isEqualByComparingTo("300"); // 20 x (130 - 115)
        assertThat(p.getRealizedPnl()).isEqualByComparingTo("300");
        assertThat(p.getQuantity()).isEqualTo(20);
        assertThat(p.averagePrice()).isEqualByComparingTo("115");

        p.reserve(20);
        assertThat(p.sellReserved(20, bd("110"))).isEqualByComparingTo("-100"); // a loss of 20 x 5
        assertThat(p.getRealizedPnl()).isEqualByComparingTo("200");
        assertThat(p.getQuantity()).isZero();
        assertThat(p.getCostBasis()).isEqualByComparingTo("0");
        assertThat(p.averagePrice()).isNull();
    }

    @Test
    void sellingTheLastShareRemovesExactlyAllRemainingCostWithoutRoundingDrift() {
        Position p = position();
        p.buy(3, bd("100.05")); // cost 300.15, average 100.05
        p.reserve(3);
        BigDecimal total = BigDecimal.ZERO;
        total = total.add(p.sellReserved(1, bd("101")));
        total = total.add(p.sellReserved(1, bd("101")));
        total = total.add(p.sellReserved(1, bd("101")));
        // proceeds 303 - cost 300.15 = 2.85 exactly, however the cost was split between the three sales
        assertThat(total).isEqualByComparingTo("2.85");
        assertThat(p.getRealizedPnl()).isEqualByComparingTo("2.85");
        assertThat(p.getCostBasis()).isEqualByComparingTo("0");
    }

    @Test
    void reservedSharesCannotBeOfferedAgain() {
        Position p = position();
        p.buy(100, bd("10"));
        p.reserve(60);
        assertThat(p.availableQuantity()).isEqualTo(40);
        assertThatThrownBy(() -> p.reserve(41)).isInstanceOf(IllegalStateException.class);
        p.reserve(40);
        assertThat(p.availableQuantity()).isZero();
        p.release(60);
        assertThat(p.availableQuantity()).isEqualTo(60);
    }

    @Test
    void onlyReservedSharesCanBeSoldAndNeverMoreThanHeld() {
        Position p = position();
        p.buy(5, bd("10"));
        assertThatThrownBy(() -> p.sellReserved(1, bd("10"))).isInstanceOf(IllegalStateException.class);
        p.reserve(5);
        assertThatThrownBy(() -> p.release(6)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> p.sellReserved(6, bd("10"))).isInstanceOf(IllegalStateException.class);
    }
}
