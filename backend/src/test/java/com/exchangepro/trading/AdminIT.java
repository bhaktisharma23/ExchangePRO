package com.exchangepro.trading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.exchangepro.support.StompTestClient;
import com.exchangepro.system.MaintenanceJobs;
import io.zonky.test.db.AutoConfigureEmbeddedDatabase;
import io.zonky.test.db.AutoConfigureEmbeddedDatabase.DatabaseProvider;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** Phase 9 admin operations, monitoring endpoints, Prometheus security, security headers, maintenance. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureEmbeddedDatabase(provider = DatabaseProvider.ZONKY)
@Import(com.exchangepro.support.TestInfrastructure.class)
@ActiveProfiles("test")
@SuppressWarnings({"unchecked", "rawtypes"})
class AdminIT extends TradingItSupport {

    private static final String SYMBOL = "BAJAJFINSV";

    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private MaintenanceJobs maintenance;

    private HttpHeaders admin() {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(adminToken());
        h.setContentType(MediaType.APPLICATION_JSON);
        return h;
    }

    private ResponseEntity<Map> asAdmin(HttpMethod method, String path, Object body) {
        return http.exchange(path, method, new HttpEntity<>(body, admin()), Map.class);
    }

    private UUID adminId() {
        return jdbc.queryForObject("select id from users where email = 'admin@exchangepro.test'", UUID.class);
    }

    @Test
    void adminEndpointsAreForAdministratorsOnly() {
        TestUser user = newUser();
        for (String path : List.of("/api/v1/admin/system", "/api/v1/admin/orders", "/api/v1/admin/trades",
                "/api/v1/admin/instruments", "/api/v1/admin/users")) {
            assertThat(get(user, path).getStatusCode()).as(path).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(http.getForEntity(path, Map.class).getStatusCode()).as(path).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        ResponseEntity<Map> patch = http.exchange("/api/v1/admin/instruments/" + SYMBOL, HttpMethod.PATCH,
                new HttpEntity<>(Map.of("tradingEnabled", false), headers(user)), Map.class);
        assertThat(patch.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void disablingAUserLocksThemOutImmediatelyEverywhere() throws Exception {
        TestUser victim = newUser();
        assertThat(account(victim)).isNotNull();
        var ws = StompTestClient.connect(port, victim.token());

        Map disabled = asAdmin(HttpMethod.PATCH, "/api/v1/admin/users/" + victim.userId(), Map.of("enabled", false)).getBody();
        assertThat(disabled).containsEntry("enabled", false);

        // The access token is still unexpired, yet it is refused at once.
        ResponseEntity<Map> refused = get(victim, "/api/v1/accounts/me");
        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(refused.getBody().get("code")).isEqualTo("ACCOUNT_DISABLED");
        await().atMost(Duration.ofSeconds(10)).until(() -> !ws.session().isConnected());
        String email = jdbc.queryForObject("select email from users where id = ?", String.class, victim.userId());
        assertThat(http.postForEntity("/api/v1/auth/login", Map.of("email", email, "password", "Password123"), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where user_id = ? and revoked_at is null",
                Long.class, victim.userId())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from audit_log where action = 'USER_DISABLED' and entity_id = ?",
                Long.class, victim.userId())).isEqualTo(1);

        asAdmin(HttpMethod.PATCH, "/api/v1/admin/users/" + victim.userId(), Map.of("enabled", true));
        assertThat(get(victim, "/api/v1/accounts/me").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(http.postForEntity("/api/v1/auth/login", Map.of("email", email, "password", "Password123"), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void anAdministratorCannotDisableThemself() {
        ResponseEntity<Map> r = asAdmin(HttpMethod.PATCH, "/api/v1/admin/users/" + adminId(), Map.of("enabled", false));
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    void haltingAnInstrumentRefusesNewOrdersButAllowsCancellation() {
        TestUser trader = newUser();
        Map resting = limit(trader, SYMBOL, "BUY", 1, "2.00");
        try {
            Map halted = asAdmin(HttpMethod.PATCH, "/api/v1/admin/instruments/" + SYMBOL, Map.of("tradingEnabled", false)).getBody();
            assertThat(halted).containsEntry("tradingEnabled", false);

            ResponseEntity<Map> refused = place(trader, UUID.randomUUID().toString(), limitBody(SYMBOL, "BUY", 1, "2.00"));
            assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(refused.getBody().get("code")).isEqualTo("TRADING_HALTED");
            assertThat(cancel(trader, resting.get("orderId")).get("status")).isEqualTo("CANCELLED");

            Map overview = asAdmin(HttpMethod.GET, "/api/v1/admin/system", null).getBody();
            assertThat((List) ((Map) overview.get("trading")).get("tradingHalted")).contains(SYMBOL);
        } finally {
            asAdmin(HttpMethod.PATCH, "/api/v1/admin/instruments/" + SYMBOL, Map.of("tradingEnabled", true));
        }
        assertThat(limit(trader, SYMBOL, "BUY", 1, "2.00").get("status")).isEqualTo("OPEN");
        assertThat(jdbc.queryForObject("select count(*) from audit_log where action in ('TRADING_HALTED','TRADING_RESUMED') "
                + "and details ->> 'symbol' = ?", Long.class, SYMBOL)).isGreaterThanOrEqualTo(2);
    }

    @Test
    void ordersAndTradesOfAllUsersCanBeMonitoredAndFiltersAreInjectionSafe() {
        TestUser seller = newUser();
        TestUser buyer = newUser();
        giveShares(seller, SYMBOL, 3, "1.00");
        limit(seller, SYMBOL, "SELL", 3, "3.00");
        Map buy = limit(buyer, SYMBOL, "BUY", 3, "3.00");

        Map orders = asAdmin(HttpMethod.GET, "/api/v1/admin/orders?symbol=" + SYMBOL + "&status=FILLED&size=100", null).getBody();
        assertThat((List<Map>) orders.get("content")).anySatisfy(o -> assertThat(o)
                .containsEntry("orderId", buy.get("orderId")).containsEntry("trader", "Trader").containsKey("email"));
        Map trades = asAdmin(HttpMethod.GET, "/api/v1/admin/trades?symbol=" + SYMBOL, null).getBody();
        assertThat((List<Map>) trades.get("content")).anySatisfy(t -> assertThat(t)
                .containsEntry("buyOrderId", buy.get("orderId")).containsKeys("buyer", "seller"));

        // Malicious filter values are plain data (bind parameters): no error, no rows, tables intact.
        ResponseEntity<Map> attack = asAdmin(HttpMethod.GET,
                "/api/v1/admin/orders?symbol=x' OR '1'='1&trader=%' OR 1=1; drop table users; --", null);
        assertThat(attack.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat((List) attack.getBody().get("content")).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from users", Long.class)).isPositive();
    }

    @Test
    void systemOverviewReportsComponentsTradingAndActivity() {
        Map o = asAdmin(HttpMethod.GET, "/api/v1/admin/system", null).getBody();
        assertThat(o.get("status")).isEqualTo("UP");
        assertThat((Map) o.get("components")).containsEntry("db", "UP").containsEntry("kafka", "UP")
                .containsEntry("redis", "UP").containsEntry("outbox", "UP");
        assertThat((Map) o.get("trading")).containsEntry("engineRunning", true).containsEntry("instruments", 43);
        assertThat((Map) o.get("activity")).containsKeys("users", "ordersToday", "tradesToday", "turnoverToday");
        assertThat((Map) o.get("runtime")).containsKeys("heapUsedMb", "uptimeSeconds");
    }

    @Test
    void prometheusEndpointNeedsTheScrapePassword() {
        assertThat(http.getForEntity("/actuator/prometheus", String.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        HttpHeaders wrong = new HttpHeaders();
        wrong.setBasicAuth("prometheus", "wrong");
        assertThat(http.exchange("/actuator/prometheus", HttpMethod.GET, new HttpEntity<>(wrong), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        HttpHeaders right = new HttpHeaders();
        right.set(HttpHeaders.AUTHORIZATION, "Basic " + Base64.getEncoder()
                .encodeToString("prometheus:test-only-scrape-password".getBytes(StandardCharsets.UTF_8)));
        ResponseEntity<String> scrape = http.exchange("/actuator/prometheus", HttpMethod.GET, new HttpEntity<>(right), String.class);
        assertThat(scrape.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(scrape.getBody()).contains("exchangepro_outbox_pending", "jvm_memory_used_bytes", "http_server_requests");
    }

    @Test
    void apiResponsesCarrySecurityHeaders() {
        HttpHeaders h = get(newUser(), "/api/v1/accounts/me").getHeaders();
        assertThat(h.getFirst("Content-Security-Policy")).isEqualTo("default-src 'none'; frame-ancestors 'none'");
        assertThat(h.getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(h.getFirst("X-Frame-Options")).isEqualTo("DENY");
        assertThat(h.getFirst("Referrer-Policy")).isEqualTo("no-referrer");
        assertThat(h.getFirst("Permissions-Policy")).contains("camera=()");
    }

    @Test
    void maintenanceDeletesLongExpiredRefreshTokensOnly() {
        TestUser user = newUser();
        UUID old = UUID.randomUUID();
        jdbc.update("insert into refresh_tokens (id, user_id, family_id, token_hash, issued_at, expires_at) values (?, ?, ?, ?, ?, ?)",
                old, user.userId(), UUID.randomUUID(), "old-" + old, Timestamp.from(Instant.now().minus(Duration.ofDays(40))),
                Timestamp.from(Instant.now().minus(Duration.ofDays(30))));
        long liveBefore = jdbc.queryForObject("select count(*) from refresh_tokens where user_id = ? and id <> ?",
                Long.class, user.userId(), old);

        assertThat(maintenance.runOnce().refreshTokensDeleted()).isPositive();

        assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where id = ?", Long.class, old)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where user_id = ?", Long.class, user.userId()))
                .isEqualTo(liveBefore); // the current session is untouched
    }
}
