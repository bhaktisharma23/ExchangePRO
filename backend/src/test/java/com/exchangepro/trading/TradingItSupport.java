package com.exchangepro.trading;

import static org.assertj.core.api.Assertions.assertThat;

import com.exchangepro.account.AccountService;
import com.exchangepro.admin.ReconciliationService;
import com.exchangepro.portfolio.PositionService;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Helpers for trading integration tests over real HTTP and a real PostgreSQL.
 *
 * <p>Test classes share one Spring context, so they share the database AND the in-memory order books. Every
 * test therefore trades in its OWN instrument and uses fresh users, so tests cannot affect each other.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
abstract class TradingItSupport {

    @Autowired
    protected TestRestTemplate http;

    @Autowired
    protected AccountService accounts;

    @Autowired
    protected PositionService positions;

    @Autowired
    protected PlatformTransactionManager transactionManager;

    @Autowired
    protected ReconciliationService reconciliation;

    protected record TestUser(UUID userId, UUID accountId, String token) {}

    protected TestUser newUser() {
        String email = "trader-" + UUID.randomUUID() + "@example.com";
        ResponseEntity<Map> r = http.postForEntity("/api/v1/auth/register",
                Map.of("email", email, "password", "Password123", "displayName", "Trader"), Map.class);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID userId = UUID.fromString((String) ((Map) r.getBody().get("user")).get("id"));
        return new TestUser(userId, accounts.accountIdForUser(userId), (String) r.getBody().get("accessToken"));
    }

    protected String adminToken() {
        ResponseEntity<Map> r = http.postForEntity("/api/v1/auth/login",
                Map.of("email", "admin@exchangepro.test", "password", "AdminPass123"), Map.class);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
        return (String) r.getBody().get("accessToken");
    }

    /** Test-only: gives a user shares (there is no API for it; only the market maker gets issued shares). */
    protected void giveShares(TestUser user, String symbol, long quantity, String costPrice) {
        new TransactionTemplate(transactionManager).executeWithoutResult(s ->
                positions.issueShares(user.accountId(), symbol, quantity, new BigDecimal(costPrice)));
    }

    // ------------------------------------------------------------------ HTTP

    protected HttpHeaders headers(TestUser user) {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        if (user != null) {
            h.setBearerAuth(user.token());
        }
        return h;
    }

    protected ResponseEntity<Map> place(TestUser user, String key, Map<String, Object> body) {
        HttpHeaders h = headers(user);
        if (key != null) {
            h.add("Idempotency-Key", key);
        }
        return http.exchange("/api/v1/orders", HttpMethod.POST, new HttpEntity<>(body, h), Map.class);
    }

    protected static Map<String, Object> limitBody(String symbol, String side, long qty, String price) {
        Map<String, Object> m = new HashMap<>();
        m.put("symbol", symbol);
        m.put("side", side);
        m.put("type", "LIMIT");
        m.put("quantity", qty);
        m.put("limitPrice", price);
        return m;
    }

    protected static Map<String, Object> marketBody(String symbol, String side, long qty) {
        return new HashMap<>(Map.of("symbol", symbol, "side", side, "type", "MARKET", "quantity", qty));
    }

    /** Places an order that must be accepted for processing (201) and returns its body. */
    protected Map order(TestUser user, Map<String, Object> body) {
        ResponseEntity<Map> r = place(user, UUID.randomUUID().toString(), body);
        assertThat(r.getStatusCode()).as("place %s -> %s", body, r.getBody()).isEqualTo(HttpStatus.CREATED);
        return r.getBody();
    }

    protected Map limit(TestUser user, String symbol, String side, long qty, String price) {
        return order(user, limitBody(symbol, side, qty, price));
    }

    protected Map market(TestUser user, String symbol, String side, long qty) {
        return order(user, marketBody(symbol, side, qty));
    }

    protected ResponseEntity<Map> get(TestUser user, String path) {
        return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(user)), Map.class);
    }

    protected ResponseEntity<Map> delete(TestUser user, String path) {
        return http.exchange(path, HttpMethod.DELETE, new HttpEntity<>(headers(user)), Map.class);
    }

    protected Map cancel(TestUser user, Object orderId) {
        ResponseEntity<Map> r = delete(user, "/api/v1/orders/" + orderId);
        assertThat(r.getStatusCode()).as("cancel -> %s", r.getBody()).isEqualTo(HttpStatus.OK);
        return r.getBody();
    }

    protected Map account(TestUser user) {
        return get(user, "/api/v1/accounts/me").getBody();
    }

    protected Map portfolio(TestUser user) {
        return get(user, "/api/v1/portfolio").getBody();
    }

    protected List<Map> trades(TestUser user, String query) {
        return (List<Map>) get(user, "/api/v1/trades?size=100" + query).getBody().get("content");
    }

    protected static BigDecimal money(Object value) {
        return new BigDecimal((String) value);
    }

    protected static long num(Object value) {
        return ((Number) value).longValue();
    }

    protected void assertBalances(TestUser user, String available, String reserved) {
        Map a = account(user);
        assertThat(money(a.get("availableBalance"))).as("available").isEqualByComparingTo(available);
        assertThat(money(a.get("reservedBalance"))).as("reserved").isEqualByComparingTo(reserved);
    }

    /** The whole system's books add up: ledger, balances, open orders and positions. */
    protected void assertBooksBalance() {
        ReconciliationService.Report report = reconciliation.reconcile();
        assertThat(report.problems()).isEmpty();
        assertThat(report.consistent()).isTrue();
        assertThat(new BigDecimal(report.ledgerGrandTotal())).isEqualByComparingTo("0");
    }
}
