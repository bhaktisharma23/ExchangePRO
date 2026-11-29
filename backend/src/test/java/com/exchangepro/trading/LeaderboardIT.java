package com.exchangepro.trading;

import static org.assertj.core.api.Assertions.assertThat;

import com.exchangepro.leaderboard.LeaderboardService;
import io.zonky.test.db.AutoConfigureEmbeddedDatabase;
import io.zonky.test.db.AutoConfigureEmbeddedDatabase.DatabaseProvider;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/** Leaderboard ranking and privacy, and the user's own performance statistics. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureEmbeddedDatabase(provider = DatabaseProvider.ZONKY)
@Import(com.exchangepro.support.TestInfrastructure.class)
@ActiveProfiles("test")
@SuppressWarnings({"unchecked", "rawtypes"})
class LeaderboardIT extends TradingItSupport {

    private static final String SYMBOL = "EICHERMOT"; // empty book: the market-maker test cancels its quotes

    @Autowired private LeaderboardService leaderboard;

    @Test
    void ranksTradersByReturnWithoutRevealingTheirMoneyAndComputesOwnStatistics() {
        TestUser seller = newUser();
        TestUser buyer = newUser();
        TestUser idle = newUser();
        giveShares(seller, SYMBOL, 20, "1.00"); // very cheap cost basis: the seller will rank high
        limit(seller, SYMBOL, "SELL", 10, "2000.00");
        limit(buyer, SYMBOL, "BUY", 10, "2000.00");
        limit(buyer, SYMBOL, "BUY", 1, "1.00"); // stays open
        leaderboard.invalidate();

        Map board = get(buyer, "/api/v1/leaderboard").getBody();
        List<Map> top = (List<Map>) board.get("top");
        assertThat(top).isNotEmpty();
        assertThat(top).allSatisfy(e -> assertThat(e).containsOnlyKeys("rank", "displayName", "returnPercent", "trades", "you"));
        assertThat(board.toString()).doesNotContain(seller.accountId().toString(), "availableBalance", "equity");
        // Ranks are 1..n in order of return.
        for (int i = 1; i < top.size(); i++) {
            assertThat(money(top.get(i - 1).get("returnPercent"))).isGreaterThanOrEqualTo(money(top.get(i).get("returnPercent")));
            assertThat(num(top.get(i).get("rank"))).isEqualTo(i + 1);
        }

        Map me = (Map) board.get("you");
        assertThat(me).containsEntry("you", true).containsEntry("displayName", "Trader");
        assertThat(num(me.get("trades"))).isEqualTo(1);

        // Own statistics agree with the portfolio and with the leaderboard.
        Map perf = get(buyer, "/api/v1/portfolio/performance").getBody();
        Map portfolio = portfolio(buyer);
        BigDecimal equity = money(portfolio.get("totalEquity"));
        assertThat(money(perf.get("totalEquity"))).isEqualByComparingTo(equity);
        assertThat(money(perf.get("startingCapital"))).isEqualByComparingTo("100000");
        BigDecimal expectedPct = equity.subtract(new BigDecimal("100000")).multiply(BigDecimal.valueOf(100))
                .divide(new BigDecimal("100000"), 2, RoundingMode.HALF_EVEN);
        assertThat(money(perf.get("returnPercent"))).isEqualByComparingTo(expectedPct);
        assertThat(money(me.get("returnPercent"))).isEqualByComparingTo(expectedPct);
        assertThat(perf).containsEntry("ordersPlaced", 2).containsEntry("ordersFilled", 1).containsEntry("openOrders", 1)
                .containsEntry("trades", 1).containsEntry("buyTrades", 1).containsEntry("sellTrades", 0);
        assertThat(money(perf.get("turnover"))).isEqualByComparingTo("20000");
        assertThat(money(perf.get("fillRatePercent"))).isEqualByComparingTo("50");
        assertThat(money(perf.get("makerSharePercent"))).isEqualByComparingTo("0"); // the buyer was the taker
        assertThat(num(perf.get("rank"))).isEqualTo(num(me.get("rank")));

        // The seller (cheap shares, sold high) is ahead of the buyer; someone who never traded is not listed.
        Map sellerView = (Map) get(seller, "/api/v1/leaderboard").getBody().get("you");
        assertThat(num(sellerView.get("rank"))).isLessThan(num(me.get("rank")));
        assertThat(get(idle, "/api/v1/leaderboard").getBody().get("you")).isNull();
    }
}
