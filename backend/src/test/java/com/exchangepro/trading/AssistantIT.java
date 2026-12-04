package com.exchangepro.trading;

import static org.assertj.core.api.Assertions.assertThat;

import com.exchangepro.marketdata.simulation.SimulatedMarketDataProvider;
import io.zonky.test.db.AutoConfigureEmbeddedDatabase;
import io.zonky.test.db.AutoConfigureEmbeddedDatabase.DatabaseProvider;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

/** The beginner's assistant over real HTTP: pros and cons of an order, and question answering. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureEmbeddedDatabase(provider = DatabaseProvider.ZONKY)
@Import(com.exchangepro.support.TestInfrastructure.class)
@ActiveProfiles("test")
@SuppressWarnings({"unchecked", "rawtypes"})
class AssistantIT extends TradingItSupport {

    private static final String INSIGHT = "/api/v1/assistant/trade-insight";

    @Autowired private SimulatedMarketDataProvider provider;

    @BeforeEach
    void pricesExist() {
        provider.tick();
    }

    private static List<String> codes(Map insight, String column) {
        return ((List<Map>) insight.get(column)).stream().map(p -> (String) p.get("code")).toList();
    }

    private Map insight(TestUser user, String query) {
        ResponseEntity<Map> r = get(user, INSIGHT + "?" + query);
        assertThat(r.getStatusCode()).as("%s -> %s", query, r.getBody()).isEqualTo(HttpStatus.OK);
        return r.getBody();
    }

    private ResponseEntity<Map> ask(TestUser user, Map<String, Object> body) {
        return http.exchange("/api/v1/assistant/ask", HttpMethod.POST, new HttpEntity<>(body, headers(user)), Map.class);
    }

    private String lastPrice(TestUser user, String symbol) {
        return (String) ((Map) get(user, "/api/v1/market/quotes/" + symbol).getBody().get("quote")).get("lastPrice");
    }

    @Test
    void prosAndConsOfABuyAreBasedOnSimulatedHistoryAndCarryTheDisclaimer() {
        TestUser user = newUser();
        Map insight = insight(user, "symbol=TCS&side=BUY&type=MARKET&quantity=1");

        assertThat(insight).containsEntry("symbol", "TCS").containsEntry("side", "BUY");
        assertThat(codes(insight, "pros")).contains("MARKET_FAST", "SMALL_POSITION", "DIVERSIFICATION");
        assertThat(codes(insight, "cons")).contains("MARKET_PRICE_NOT_GUARANTEED");
        assertThat((Map) insight.get("source")).containsEntry("label", "SIMULATED DATA");
        assertThat((String) insight.get("disclaimer")).contains("not 100% accurate").contains("not financial advice");
        assertThat((String) insight.get("basis")).contains("SIMULATED price history").contains("your own cash");
        Map stats = (Map) insight.get("statistics");
        assertThat(num(stats.get("days"))).isGreaterThanOrEqualTo(10);
        assertThat(money(stats.get("lastPrice"))).isPositive();
        assertThat(insight.get("orderValue")).isInstanceOf(String.class); // money is never a JSON number
    }

    @Test
    void personalPointsUseTheUsersOwnCashAndShares() {
        TestUser user = newUser();
        String price = lastPrice(user, "INFY");

        Map tooBig = insight(user, "symbol=INFY&side=BUY&type=LIMIT&quantity=100000&limitPrice=" + price);
        assertThat(codes(tooBig, "cons")).contains("NOT_ENOUGH_CASH");

        Map noShares = insight(user, "symbol=INFY&side=SELL&type=LIMIT&quantity=1&limitPrice=" + price);
        assertThat(codes(noShares, "cons")).contains("NOT_ENOUGH_SHARES");

        giveShares(user, "INFY", 10, "1.00");
        Map profit = insight(user, "symbol=INFY&side=SELL&type=LIMIT&quantity=5&limitPrice=" + price);
        assertThat(codes(profit, "pros")).contains("LOCKS_IN_PROFIT", "PARTIAL_SALE");
        assertThat(codes(profit, "cons")).doesNotContain("NOT_ENOUGH_SHARES");
    }

    @Test
    void administratorsWithoutAnAccountGetMarketPointsOnly() {
        TestUser admin = new TestUser(null, null, adminToken());
        Map insight = insight(admin, "symbol=SBIN&side=BUY&type=MARKET&quantity=1");
        assertThat(codes(insight, "pros")).doesNotContain("SMALL_POSITION", "DIVERSIFICATION");
        assertThat((String) insight.get("basis")).doesNotContain("your own cash");
    }

    @Test
    void invalidRequestsAreRefused() {
        TestUser user = newUser();
        assertThat(get(user, INSIGHT + "?symbol=NOPE&side=BUY&type=MARKET&quantity=1").getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(get(user, INSIGHT + "?symbol=TCS&side=BUY&type=LIMIT&quantity=1").getStatusCode())
                .as("limit order without a price").isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(get(user, INSIGHT + "?symbol=TCS&side=BUY&type=MARKET&quantity=0").getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(get(user, INSIGHT + "?symbol=TCS&side=HOLD&type=MARKET&quantity=1").getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(get(null, INSIGHT + "?symbol=TCS&side=BUY&type=MARKET&quantity=1").getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(ask(null, Map.of("question", "what is a share")).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void questionsAreAnsweredFromTheGuideFromMarketDataOrHonestlyNot() {
        TestUser user = newUser();

        Map knowledge = ask(user, Map.of("question", "What is a limit order?")).getBody();
        assertThat(knowledge).containsEntry("kind", "KNOWLEDGE").containsEntry("title", "What is a limit order?");
        assertThat((List) knowledge.get("related")).isNotEmpty();
        assertThat((String) knowledge.get("disclaimer")).contains("not 100% accurate");

        Map market = ask(user, Map.of("question", "tell me about tcs")).getBody();
        assertThat(market).containsEntry("kind", "MARKET_DATA").containsEntry("symbol", "TCS");
        assertThat((String) market.get("answer")).contains("SIMULATED DATA").contains("Volatility")
                .doesNotContain("null");
        assertThat((Map) market.get("source")).containsEntry("label", "SIMULATED DATA");

        Map advice = ask(user, Map.of("question", "Should I buy Infosys now?")).getBody();
        assertThat(advice).containsEntry("kind", "GUIDANCE").containsEntry("symbol", "INFY");
        assertThat((String) advice.get("answer")).contains("can't tell you what to buy");

        Map unknown = ask(user, Map.of("question", "who won the cricket match yesterday")).getBody();
        assertThat(unknown).containsEntry("kind", "NOT_FOUND");
        assertThat((List) unknown.get("related")).isNotEmpty();

        Map byTopic = ask(user, Map.of("topicId", "ipo")).getBody();
        assertThat(byTopic).containsEntry("kind", "KNOWLEDGE").containsEntry("title", "What is an IPO?");

        assertThat(ask(user, Map.of("topicId", "no-such-topic")).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(ask(user, Map.of("question", "x".repeat(501))).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(ask(user, Map.of()).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        Map topics = get(user, "/api/v1/assistant/topics").getBody();
        assertThat((List) topics.get("starters")).hasSize(5);
        assertThat((List) topics.get("all")).hasSizeGreaterThanOrEqualTo(50);
    }
}
