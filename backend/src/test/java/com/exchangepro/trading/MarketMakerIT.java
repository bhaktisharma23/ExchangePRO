package com.exchangepro.trading;

import static org.assertj.core.api.Assertions.assertThat;

import com.exchangepro.account.Account;
import com.exchangepro.account.AccountKind;
import com.exchangepro.audit.AuditService;
import com.exchangepro.instrument.InstrumentService;
import com.exchangepro.marketdata.LiveMarketState;
import com.exchangepro.marketmaker.MarketMakerProperties;
import com.exchangepro.marketmaker.MarketMakerService;
import com.exchangepro.matching.MatchingEngineService;
import com.exchangepro.user.UserService;
import io.zonky.test.db.AutoConfigureEmbeddedDatabase;
import io.zonky.test.db.AutoConfigureEmbeddedDatabase.DatabaseProvider;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;

/**
 * The SIMULATED market maker trading through the real engine, ledger and settlement.
 * It quotes only EICHERMOT here, so the other tests' instruments are not affected.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureEmbeddedDatabase(provider = DatabaseProvider.ZONKY)
@org.springframework.context.annotation.Import(com.exchangepro.support.TestInfrastructure.class)
@ActiveProfiles("test")
@SuppressWarnings({"unchecked", "rawtypes"})
class MarketMakerIT extends TradingItSupport {

    private static final String SYMBOL = "EICHERMOT";

    @Autowired private UserService users;
    @Autowired private InstrumentService instruments;
    @Autowired private MatchingEngineService engine;
    @Autowired private TradingService trading;
    @Autowired private LiveMarketState market;
    @Autowired private AuditService audit;

    private MarketMakerService marketMaker() {
        var props = new MarketMakerProperties(true, new BigDecimal("500000000"), new BigDecimal("10000000"),
                new BigDecimal("200000"), 2, 10, 10, Duration.ofHours(1), Duration.ofHours(1));
        return new MarketMakerService(props, accounts, users, positions, instruments, engine, trading, market, audit,
                transactionManager);
    }

    @Test
    void providesLiquidityUnderTheSameRulesAsUsers() {
        MarketMakerService mm = marketMaker();
        Account account = mm.bootstrap();
        assertThat(mm.bootstrap().getId()).as("idempotent").isEqualTo(account.getId());
        assertThat(account.getKind()).isEqualTo(AccountKind.MARKET_MAKER);
        assertThat(positions.positionsOf(account.getId())).hasSize(43);

        // It is a system identity that can never log in.
        assertThat(http.postForEntity("/api/v1/auth/login",
                Map.of("email", "market-maker@system.exchangepro.invalid", "password", "Password123"), Map.class)
                .getStatusCode()).isIn(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN);

        // Two bids below and two asks above the simulated price.
        mm.refresh(SYMBOL);
        var quote = market.get(SYMBOL).orElseThrow().quote();
        List<OrderResponse> quotes = trading.openOrders(account.getId(), SYMBOL);
        assertThat(quotes).hasSize(4);
        assertThat(quotes).filteredOn(o -> o.side().name().equals("BUY"))
                .allSatisfy(o -> assertThat(o.limitPrice()).isLessThanOrEqualTo(quote.bid()));
        assertThat(quotes).filteredOn(o -> o.side().name().equals("SELL"))
                .allSatisfy(o -> assertThat(o.limitPrice()).isGreaterThanOrEqualTo(quote.ask()));

        // Refreshing without a price change does not churn orders.
        mm.refresh(SYMBOL);
        assertThat(trading.openOrders(account.getId(), SYMBOL)).extracting(OrderResponse::orderId)
                .containsExactlyInAnyOrderElementsOf(quotes.stream().map(OrderResponse::orderId).toList());

        // A user can buy immediately, and sell back, at the market maker's prices.
        BigDecimal bestAsk = quotes.stream().filter(o -> o.side().name().equals("SELL"))
                .map(OrderResponse::limitPrice).min(BigDecimal::compareTo).orElseThrow();
        BigDecimal bestBid = quotes.stream().filter(o -> o.side().name().equals("BUY"))
                .map(OrderResponse::limitPrice).max(BigDecimal::compareTo).orElseThrow();
        TestUser user = newUser();
        Map buy = market(user, SYMBOL, "BUY", 3);
        assertThat(buy.get("status")).isEqualTo("FILLED");
        assertThat(money(buy.get("averagePrice"))).isEqualByComparingTo(bestAsk);
        Map sell = market(user, SYMBOL, "SELL", 3);
        assertThat(sell.get("status")).isEqualTo("FILLED");
        assertThat(money(sell.get("averagePrice"))).isEqualByComparingTo(bestBid);

        // Buying at the ask and selling at the bid costs exactly the spread, and the books still balance.
        BigDecimal spreadCost = bestAsk.subtract(bestBid).multiply(BigDecimal.valueOf(3));
        assertBalances(user, new BigDecimal("100000").subtract(spreadCost).toPlainString(), "0");
        assertBooksBalance();

        // Clean up: withdraw the quotes so EICHERMOT's book is empty again.
        trading.openOrders(account.getId(), SYMBOL)
                .forEach(o -> trading.cancelForAccount(account.getId(), account.getUserId(), o.orderId()));
        assertThat(trading.openOrders(account.getId(), SYMBOL)).isEmpty();
        assertThat(UUID.fromString(account.getId().toString())).isEqualTo(mm.accountId());
    }
}
