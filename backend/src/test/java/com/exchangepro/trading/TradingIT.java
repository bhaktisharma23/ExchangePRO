package com.exchangepro.trading;

import static org.assertj.core.api.Assertions.assertThat;

import io.zonky.test.db.AutoConfigureEmbeddedDatabase;
import io.zonky.test.db.AutoConfigureEmbeddedDatabase.DatabaseProvider;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

/**
 * Trading API, ledger, settlement and portfolio, end to end over HTTP against PostgreSQL 16.
 * Each test trades in its own instrument (see {@link TradingItSupport}).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureEmbeddedDatabase(provider = DatabaseProvider.ZONKY)
@org.springframework.context.annotation.Import(com.exchangepro.support.TestInfrastructure.class)
@ActiveProfiles("test")
@SuppressWarnings({"unchecked", "rawtypes"})
class TradingIT extends TradingItSupport {

    // ------------------------------------------------------------------ reservation and release

    @Test
    void limitBuyReservesFundsAndCancellationReleasesThem() {
        TestUser buyer = newUser();
        Map order = limit(buyer, "RELIANCE", "BUY", 10, "100.00");

        assertThat(order.get("status")).isEqualTo("OPEN");
        assertThat(money(order.get("reservedAmount"))).isEqualByComparingTo("1000");
        assertBalances(buyer, "99000", "1000");

        Map cancelled = cancel(buyer, order.get("orderId"));
        assertThat(cancelled.get("status")).isEqualTo("CANCELLED");
        assertThat(num(cancelled.get("cancelledQuantity"))).isEqualTo(10);
        assertThat(money(cancelled.get("reservedAmount"))).isEqualByComparingTo("0");
        assertBalances(buyer, "100000", "0");

        // Cancelling again is harmless and changes nothing.
        assertThat(cancel(buyer, order.get("orderId")).get("status")).isEqualTo("CANCELLED");
        assertBalances(buyer, "100000", "0");

        // The statement shows opening balance, reservation and release; the lines add up to the balance.
        List<Map> lines = (List<Map>) get(buyer, "/api/v1/accounts/me/ledger").getBody().get("content");
        assertThat(lines).extracting(l -> l.get("type"))
                .contains("OPENING_BALANCE", "ORDER_RESERVE", "ORDER_RELEASE");
        BigDecimal total = lines.stream().map(l -> money(l.get("amount"))).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(total).isEqualByComparingTo("100000");
        assertBooksBalance();
    }

    // ------------------------------------------------------------------ settlement

    @Test
    void aTradeSettlesCashSharesBothOrdersPositionsAndPnl() {
        TestUser seller = newUser();
        TestUser buyer = newUser();
        giveShares(seller, "TCS", 50, "90.00");

        Map sell = limit(seller, "TCS", "SELL", 20, "100.00");
        assertThat(sell.get("status")).isEqualTo("OPEN");
        // Buy 30 at up to 101: 20 trade at the seller's 100 (price improvement), 10 rest at 101.
        Map buy = limit(buyer, "TCS", "BUY", 30, "101.00");

        assertThat(buy.get("status")).isEqualTo("PARTIALLY_FILLED");
        assertThat(num(buy.get("filledQuantity"))).isEqualTo(20);
        assertThat(num(buy.get("openQuantity"))).isEqualTo(10);
        assertThat(money(buy.get("averagePrice"))).isEqualByComparingTo("100");
        assertThat(money(buy.get("reservedAmount"))).isEqualByComparingTo("1010"); // 10 x 101 still reserved

        // Buyer paid 2000 for 20 shares; 1010 stays reserved; the 20 of price improvement came back.
        assertBalances(buyer, "96990", "1010");
        assertBalances(seller, "102000", "0");
        Map sellNow = get(seller, "/api/v1/orders/" + sell.get("orderId")).getBody();
        assertThat(sellNow.get("status")).isEqualTo("FILLED");

        // Trade history, each from its own side; the counterparty is not revealed.
        Map buyerTrade = trades(buyer, "&symbol=TCS").getFirst();
        assertThat(buyerTrade).containsEntry("side", "BUY").containsEntry("liquidity", "TAKER")
                .containsEntry("orderId", buy.get("orderId")).doesNotContainKeys("sellAccountId", "buyAccountId");
        assertThat(money(buyerTrade.get("value"))).isEqualByComparingTo("2000");
        Map sellerTrade = trades(seller, "&symbol=TCS").getFirst();
        assertThat(sellerTrade).containsEntry("side", "SELL").containsEntry("liquidity", "MAKER")
                .containsEntry("tradeId", buyerTrade.get("tradeId"));

        // Positions: average price and realized P&L.
        Map sellerHolding = holding(seller, "TCS");
        assertThat(num(sellerHolding.get("quantity"))).isEqualTo(30);
        assertThat(money(sellerHolding.get("averagePrice"))).isEqualByComparingTo("90");
        assertThat(money(sellerHolding.get("realizedPnl"))).isEqualByComparingTo("200"); // 20 x (100 - 90)
        Map buyerPortfolio = portfolio(buyer);
        Map buyerHolding = holding(buyer, "TCS");
        assertThat(num(buyerHolding.get("quantity"))).isEqualTo(20);
        assertThat(money(buyerHolding.get("averagePrice"))).isEqualByComparingTo("100");
        assertThat(money(buyerHolding.get("costBasis"))).isEqualByComparingTo("2000");
        // Unrealized P&L at the latest SIMULATED price: quantity x last - cost.
        BigDecimal last = money(buyerHolding.get("lastPrice"));
        assertThat(money(buyerHolding.get("unrealizedPnl")))
                .isEqualByComparingTo(last.multiply(BigDecimal.valueOf(20)).subtract(new BigDecimal("2000")));
        assertThat((Map) buyerPortfolio.get("priceSource")).containsEntry("label", "SIMULATED DATA")
                .containsEntry("realTime", false);

        // Cancel the rest: its reservation comes back.
        cancel(buyer, buy.get("orderId"));
        assertBalances(buyer, "98000", "0");
        assertBooksBalance();
    }

    @Test
    void sellingWithAnOpenSellOrderUsesOnlyUnreservedSharesAndLossesAreRealizedToo() {
        TestUser seller = newUser();
        TestUser buyer = newUser();
        giveShares(seller, "ASIANPAINT", 10, "100.00");
        limit(buyer, "ASIANPAINT", "BUY", 10, "95.00");

        Map sale = market(seller, "ASIANPAINT", "SELL", 4); // sells at the buyer's 95: a loss of 4 x 5
        assertThat(sale.get("status")).isEqualTo("FILLED");
        Map h = holding(seller, "ASIANPAINT");
        assertThat(money(h.get("realizedPnl"))).isEqualByComparingTo("-20");
        assertThat(num(h.get("quantity"))).isEqualTo(6);
        assertBalances(seller, "100380", "0");
        assertBooksBalance();
    }

    @Test
    void marketBuyWalksTheBookAndCancelsWhatCannotBeFilled() {
        TestUser seller = newUser();
        TestUser buyer = newUser();
        TestUser late = newUser();
        giveShares(seller, "HDFCBANK", 100, "90.00");
        limit(seller, "HDFCBANK", "SELL", 10, "100.00");
        limit(seller, "HDFCBANK", "SELL", 10, "101.00");

        Map buy = market(buyer, "HDFCBANK", "BUY", 15);
        assertThat(buy.get("status")).isEqualTo("FILLED");
        assertThat(money(buy.get("averagePrice"))).isEqualByComparingTo("100.3333"); // (1000 + 505) / 15
        assertBalances(buyer, "98495", "0");

        // Only 5 left: 5 fill, the other 10 are cancelled and nothing stays reserved.
        Map partial = market(late, "HDFCBANK", "BUY", 15);
        assertThat(partial.get("status")).isEqualTo("CANCELLED");
        assertThat(num(partial.get("filledQuantity"))).isEqualTo(5);
        assertThat(num(partial.get("cancelledQuantity"))).isEqualTo(10);
        assertBalances(late, "99495", "0");
        assertBooksBalance();
    }

    @Test
    void marketOrderWithoutLiquidityIsRejectedAndMovesNoMoney() {
        TestUser buyer = newUser();
        Map buy = market(buyer, "ICICIBANK", "BUY", 5);
        assertThat(buy.get("status")).isEqualTo("REJECTED");
        assertThat(buy.get("rejectReason")).isEqualTo("NO_LIQUIDITY");
        assertBalances(buyer, "100000", "0");
    }

    // ------------------------------------------------------------------ safeguards

    @Test
    void cannotSpendMoreThanTheAvailableBalance() {
        TestUser buyer = newUser();
        Map tooBig = limit(buyer, "HINDUNILVR", "BUY", 1001, "100.00"); // 100,100 > 100,000
        assertThat(tooBig.get("status")).isEqualTo("REJECTED");
        assertThat(tooBig.get("rejectReason")).isEqualTo("INSUFFICIENT_FUNDS");
        assertBalances(buyer, "100000", "0");

        Map all = limit(buyer, "HINDUNILVR", "BUY", 1000, "100.00"); // exactly everything
        assertThat(all.get("status")).isEqualTo("OPEN");
        assertBalances(buyer, "0", "100000");
        // Reserved money cannot be spent again.
        assertThat(limit(buyer, "HINDUNILVR", "BUY", 1, "0.05").get("rejectReason")).isEqualTo("INSUFFICIENT_FUNDS");

        cancel(buyer, all.get("orderId"));
        assertBalances(buyer, "100000", "0");
        assertBooksBalance();
    }

    @Test
    void cannotSellSharesThatAreNotHeldOrAlreadyOffered() {
        TestUser nobody = newUser();
        assertThat(limit(nobody, "ITC", "SELL", 1, "100.00").get("rejectReason")).isEqualTo("INSUFFICIENT_SHARES");

        TestUser holder = newUser();
        giveShares(holder, "ITC", 10, "50.00");
        assertThat(limit(holder, "ITC", "SELL", 6, "500.00").get("status")).isEqualTo("OPEN");
        assertThat(limit(holder, "ITC", "SELL", 5, "500.00").get("rejectReason")).isEqualTo("INSUFFICIENT_SHARES");
        assertThat(market(holder, "ITC", "SELL", 5).get("rejectReason")).isEqualTo("INSUFFICIENT_SHARES");
        assertThat(limit(holder, "ITC", "SELL", 4, "500.00").get("status")).isEqualTo("OPEN");

        Map h = holding(holder, "ITC");
        assertThat(num(h.get("reservedQuantity"))).isEqualTo(10);
        assertThat(num(h.get("availableQuantity"))).isZero();
        assertBooksBalance();
    }

    // ------------------------------------------------------------------ idempotency

    @Test
    void retryingWithTheSameIdempotencyKeyNeverPlacesASecondOrder() {
        TestUser buyer = newUser();
        String key = UUID.randomUUID().toString();
        Map<String, Object> body = limitBody("SBIN", "BUY", 10, "100.00");

        ResponseEntity<Map> first = place(buyer, key, body);
        ResponseEntity<Map> retry = place(buyer, key, body);

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(first.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("false");
        assertThat(retry.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(retry.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(retry.getBody().get("orderId")).isEqualTo(first.getBody().get("orderId"));
        assertBalances(buyer, "99000", "1000"); // reserved once, not twice
        assertThat(num(get(buyer, "/api/v1/orders?symbol=SBIN").getBody().get("totalElements"))).isEqualTo(1);

        // Same key, different order: refused.
        ResponseEntity<Map> reused = place(buyer, key, limitBody("SBIN", "BUY", 11, "100.00"));
        assertThat(reused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(reused.getBody().get("code")).isEqualTo("IDEMPOTENCY_KEY_REUSED");

        // The key is per user: another user may use the same key.
        assertThat(place(newUser(), key, body).getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }

    @Test
    void anIdempotencyKeyIsRequired() {
        TestUser buyer = newUser();
        ResponseEntity<Map> missing = place(buyer, null, limitBody("SBIN", "BUY", 1, "100.00"));
        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(missing.getBody().get("code")).isEqualTo("VALIDATION_FAILED");
        assertThat(place(buyer, "short", limitBody("SBIN", "BUY", 1, "100.00")).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    // ------------------------------------------------------------------ validation and authorization

    @Test
    void invalidOrdersAreRejectedUpFrontWithAReason() {
        TestUser user = newUser();
        assertInvalid(user, limitBody("BHARTIARTL", "BUY", 1, "100.03"), HttpStatus.UNPROCESSABLE_ENTITY,
                "INVALID_ORDER", "PRICE_NOT_ON_TICK");
        Map<String, Object> marketWithPrice = marketBody("BHARTIARTL", "BUY", 1);
        marketWithPrice.put("limitPrice", "100.00");
        assertInvalid(user, marketWithPrice, HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_ORDER", "PRICE_NOT_ALLOWED");
        Map<String, Object> limitWithoutPrice = marketBody("BHARTIARTL", "BUY", 1);
        limitWithoutPrice.put("type", "LIMIT");
        assertInvalid(user, limitWithoutPrice, HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_ORDER", "PRICE_REQUIRED");
        assertInvalid(user, limitBody("BHARTIARTL", "BUY", 0, "100.00"), HttpStatus.BAD_REQUEST,
                "VALIDATION_FAILED", null);
        assertInvalid(user, limitBody("BHARTIARTL", "BUY", 1, "-5"), HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", null);
        assertInvalid(user, limitBody("NOSUCHSTOCK", "BUY", 1, "100.00"), HttpStatus.NOT_FOUND,
                "RESOURCE_NOT_FOUND", null);
        Map<String, Object> badSide = limitBody("BHARTIARTL", "HOLD", 1, "100.00");
        assertInvalid(user, badSide, HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST", null);
        assertBalances(user, "100000", "0");
        assertThat(num(get(user, "/api/v1/orders").getBody().get("totalElements"))).isZero();
    }

    private void assertInvalid(TestUser user, Map<String, Object> body, HttpStatus status, String code,
                               String reason) {
        ResponseEntity<Map> r = place(user, UUID.randomUUID().toString(), body);
        assertThat(r.getStatusCode()).as("%s", body).isEqualTo(status);
        assertThat(r.getBody().get("code")).isEqualTo(code);
        if (reason != null) {
            assertThat(r.getBody().get("reason")).isEqualTo(reason);
        }
    }

    @Test
    void tradingRequiresAuthentication() {
        ResponseEntity<Map> r = http.exchange("/api/v1/orders", HttpMethod.POST,
                new HttpEntity<>(limitBody("LT", "BUY", 1, "1.00"), headers(null)), Map.class);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(http.getForEntity("/api/v1/portfolio", Map.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(http.getForEntity("/api/v1/trades", Map.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void usersCanNeitherSeeNorCancelOtherUsersOrders() {
        TestUser alice = newUser();
        TestUser mallory = newUser();
        Map order = limit(alice, "KOTAKBANK", "BUY", 1, "100.00");
        String path = "/api/v1/orders/" + order.get("orderId");

        assertThat(get(mallory, path).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(delete(mallory, path).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(num(get(mallory, "/api/v1/orders").getBody().get("totalElements"))).isZero();
        assertThat(get(alice, path).getBody().get("status")).isEqualTo("OPEN"); // untouched
        assertBalances(alice, "99900", "100");
    }

    @Test
    void filledOrdersCannotBeCancelled() {
        TestUser seller = newUser();
        TestUser buyer = newUser();
        giveShares(seller, "AXISBANK", 5, "10.00");
        limit(seller, "AXISBANK", "SELL", 5, "20.00");
        Map buy = limit(buyer, "AXISBANK", "BUY", 5, "20.00");
        ResponseEntity<Map> r = delete(buyer, "/api/v1/orders/" + buy.get("orderId"));
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(r.getBody().get("code")).isEqualTo("ORDER_NOT_CANCELLABLE");
    }

    @Test
    void orderHistoryCanBeFilteredByStatusAndSymbol() {
        TestUser user = newUser();
        Map open = limit(user, "LT", "BUY", 1, "10.00");
        Map toCancel = limit(user, "LT", "BUY", 2, "10.00");
        cancel(user, toCancel.get("orderId"));
        market(user, "LT", "SELL", 1); // rejected: no shares

        List<Map> openOnly = (List<Map>) get(user, "/api/v1/orders?status=OPEN,PARTIALLY_FILLED").getBody().get("content");
        assertThat(openOnly).extracting(o -> o.get("orderId")).containsExactly(open.get("orderId"));
        List<Map> all = (List<Map>) get(user, "/api/v1/orders?symbol=lt").getBody().get("content");
        assertThat(all).hasSize(3);
        assertThat(all).extracting(o -> o.get("status")).containsExactly("REJECTED", "CANCELLED", "OPEN"); // newest first
    }

    @Test
    void adminReconciliationConfirmsTheBooksAndUsersCannotCallIt() {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(adminToken());
        ResponseEntity<Map> report = http.exchange("/api/v1/admin/ledger/reconciliation", HttpMethod.GET,
                new HttpEntity<>(h), Map.class);
        assertThat(report.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(report.getBody().get("consistent")).isEqualTo(true);
        assertThat(report.getBody().get("problems")).asList().isEmpty();

        ResponseEntity<Map> audit = http.exchange("/api/v1/admin/audit?size=5", HttpMethod.GET,
                new HttpEntity<>(h), Map.class);
        assertThat(audit.getStatusCode()).isEqualTo(HttpStatus.OK);

        TestUser user = newUser();
        assertThat(get(user, "/api/v1/admin/ledger/reconciliation").getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    // ------------------------------------------------------------------ helpers

    private Map holding(TestUser user, String symbol) {
        return ((List<Map>) portfolio(user).get("holdings")).stream()
                .filter(h -> symbol.equals(h.get("symbol"))).findFirst().orElseThrow();
    }
}
