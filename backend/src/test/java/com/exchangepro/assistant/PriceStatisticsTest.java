package com.exchangepro.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import com.exchangepro.assistant.PriceStatistics.Day;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Statistics checked against hand calculations (expected values computed independently). */
class PriceStatisticsTest {

    private static List<BigDecimal> closes(String... values) {
        return java.util.Arrays.stream(values).map(BigDecimal::new).toList();
    }

    @Test
    void changeOverAPeriodComparesWithTheCloseThatManyDaysAgo() {
        List<BigDecimal> c = new ArrayList<>();
        c.add(new BigDecimal("100"));
        for (int i = 0; i < 29; i++) {
            c.add(new BigDecimal("105"));
        }
        c.add(new BigDecimal("120"));
        assertThat(PriceStatistics.changePercent(c, 30)).isEqualByComparingTo("20.00");
        assertThat(PriceStatistics.changePercent(c, 31)).as("not enough history").isNull();
    }

    @Test
    void movingAverageIsTheMeanOfTheLastNCloses() {
        List<BigDecimal> c = new ArrayList<>();
        for (int i = 1; i <= 60; i++) {
            c.add(BigDecimal.valueOf(i));
        }
        assertThat(PriceStatistics.average(c, 50)).isEqualByComparingTo("35.5"); // mean of 11..60
        assertThat(PriceStatistics.average(c.subList(0, 49), 50)).isNull();
    }

    @Test
    void maxDrawdownIsTheLargestFallFromAPreviousPeak() {
        assertThat(PriceStatistics.maxDrawdown(closes("100", "200", "150", "180", "100", "250")))
                .isEqualByComparingTo("50.00");
        assertThat(PriceStatistics.maxDrawdown(closes("100", "110", "120"))).isEqualByComparingTo("0.00");
    }

    @Test
    void volatilityIsTheAnnualizedSampleStandardDeviationOfDailyReturns() {
        // Returns alternate +1% / -1%: sample sd = sqrt(0.001 / 9); x sqrt(365) = 20.14 % (checked independently).
        List<BigDecimal> c = new ArrayList<>();
        c.add(new BigDecimal("100"));
        for (int i = 0; i < 10; i++) {
            c.add(c.get(c.size() - 1).multiply(new BigDecimal(i % 2 == 0 ? "1.01" : "0.99")));
        }
        assertThat(PriceStatistics.volatility(c, 30)).isEqualByComparingTo("20.14");
        assertThat(PriceStatistics.upDaysPercent(c, 30)).isEqualByComparingTo("50.00");

        List<BigDecimal> flat = new ArrayList<>();
        for (int i = 0; i < 31; i++) {
            flat.add(new BigDecimal("250.00"));
        }
        assertThat(PriceStatistics.volatility(flat, 30)).isEqualByComparingTo("0.00");
        assertThat(PriceStatistics.volatility(flat.subList(0, 10), 30)).as("only 9 returns").isNull();
    }

    @Test
    void fullStatisticsUseTheLatestPriceAsTodaysCloseAndTheHighsAndLowsOfThePeriod() {
        List<Day> history = new ArrayList<>();
        for (int i = 0; i < 59; i++) {
            history.add(new Day(new BigDecimal("150"), new BigDecimal("200"), new BigDecimal("100")));
        }
        history.add(new Day(new BigDecimal("150"), new BigDecimal("150"), new BigDecimal("150"))); // today, forming
        PriceStatistics s = PriceStatistics.from(history, new BigDecimal("175"));

        assertThat(s.days()).isEqualTo(60);
        assertThat(s.lastPrice()).isEqualByComparingTo("175");
        assertThat(s.high52w()).isEqualByComparingTo("200");
        assertThat(s.low52w()).isEqualByComparingTo("100");
        assertThat(s.rangePositionPercent()).isEqualByComparingTo("75.00");
        assertThat(s.sma50()).isEqualByComparingTo("150.50"); // 49 x 150 + 175, / 50
        assertThat(s.vsSma50Percent()).isEqualByComparingTo("16.28"); // (175 - 150.5) / 150.5
        assertThat(s.change30dPercent()).isEqualByComparingTo("16.67");
        assertThat(s.change90dPercent()).isNull();
        assertThat(s.maxDrawdownPercent()).isEqualByComparingTo("0.00");
    }

    @Test
    void aSinglePriceGivesAMidRangePositionAndNoStatisticsThatNeedHistory() {
        PriceStatistics s = PriceStatistics.from(List.of(), new BigDecimal("500"));
        assertThat(s.days()).isEqualTo(1);
        assertThat(s.rangePositionPercent()).isEqualByComparingTo("50.00");
        assertThat(s.sma50()).isNull();
        assertThat(s.vsSma50Percent()).isNull();
        assertThat(s.volatilityPercent()).isNull();
    }
}
