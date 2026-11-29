package com.exchangepro.trading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.exchangepro.events.EventCodec;
import com.exchangepro.events.EventType;
import com.exchangepro.events.Topics;
import com.exchangepro.infrastructure.outbox.OutboxRelay;
import com.exchangepro.infrastructure.outbox.OutboxWriter;
import com.exchangepro.infrastructure.redis.LatestPriceCache;
import com.exchangepro.infrastructure.redis.LatestPriceCache.CachedPrice;
import com.exchangepro.infrastructure.redis.RateLimitFilter;
import com.exchangepro.infrastructure.redis.RateLimitProperties;
import com.exchangepro.infrastructure.redis.RateLimiter;
import com.exchangepro.instrument.InstrumentService;
import com.exchangepro.marketdata.simulation.SimulatedMarketDataProvider;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.zonky.test.db.AutoConfigureEmbeddedDatabase;
import io.zonky.test.db.AutoConfigureEmbeddedDatabase.DatabaseProvider;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Phase 6 end to end with REAL Kafka and Redis (Docker) and PostgreSQL: transactional outbox, idempotent
 * consumers, retries/dead letters, restarts, caching, rate limiting and monitoring.
 * Each test trades in its own instrument (see {@link TradingItSupport}).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureEmbeddedDatabase(provider = DatabaseProvider.ZONKY)
@Import(com.exchangepro.support.TestInfrastructure.class)
@ActiveProfiles("test")
@SuppressWarnings({"unchecked", "rawtypes"})
class EventsIT extends TradingItSupport {

    private static final Duration WAIT = Duration.ofSeconds(60);

    @Autowired private JdbcTemplate jdbc;
    @Autowired private OutboxRelay relay;
    @Autowired private OutboxWriter outbox;
    @Autowired private KafkaListenerEndpointRegistry listeners;
    @Autowired private KafkaTemplate<String, String> kafka;
    @Autowired private ConsumerFactory<String, String> consumerFactory;
    @Autowired private EventCodec codec;
    @Autowired private LatestPriceCache prices;
    @Autowired private StringRedisTemplate redis;
    @Autowired private RateLimiter limiter;
    @Autowired private SimulatedMarketDataProvider simulator;
    @Autowired private InstrumentService instruments;
    @Autowired private MeterRegistry meters;

    // ------------------------------------------------------------------ helpers

    /** Seller rests a SELL, buyer crosses it: both orders FILLED. Returns {buyOrderId, sellOrderId}. */
    private UUID[] trade(TestUser seller, TestUser buyer, String symbol) {
        giveShares(seller, symbol, 10, "90.00");
        Map sell = limit(seller, symbol, "SELL", 10, "100.00");
        Map buy = limit(buyer, symbol, "BUY", 10, "100.00");
        assertThat(buy.get("status")).isEqualTo("FILLED");
        return new UUID[] {UUID.fromString((String) buy.get("orderId")), UUID.fromString((String) sell.get("orderId"))};
    }

    private List<String> outboxTypes(UUID aggregateId) {
        return jdbc.queryForList("select event_type from outbox_events where aggregate_id = ? order by sequence_number",
                String.class, aggregateId.toString());
    }

    private long unpublished(UUID aggregateId) {
        return jdbc.queryForObject("select count(*) from outbox_events where aggregate_id = ? and published_at is null",
                Long.class, aggregateId.toString());
    }

    private long notifications(UUID orderId) {
        return jdbc.queryForObject("select count(*) from notifications where order_id = ?", Long.class, orderId);
    }

    private double consumed(String outcome) {
        var counter = meters.find("exchangepro.events.consumed").tag("consumer", "exchangepro-notifications")
                .tag("outcome", outcome).counter();
        return counter == null ? 0 : counter.count();
    }

    // ------------------------------------------------------------------ transactional outbox

    @Test
    void everyOrderChangeIsWrittenToTheOutboxInItsTransactionThenPublishedAndConsumed() {
        TestUser seller = newUser();
        TestUser buyer = newUser();
        UUID[] ids = trade(seller, buyer, "BRITANNIA");

        // Written in order, in the same transaction as the order itself.
        assertThat(outboxTypes(ids[0])).containsExactly("OrderPlaced", "OrderAccepted", "OrderFilled");
        assertThat(outboxTypes(ids[1])).containsExactly("OrderPlaced", "OrderAccepted", "OrderFilled");
        assertThat(jdbc.queryForObject("select count(*) from outbox_events where event_type = 'TradeExecuted' "
                + "and payload -> 'payload' ->> 'buyOrderId' = ?", Long.class, ids[0].toString())).isEqualTo(1);
        // Both cash balances changed in the buyer's transaction: one BalanceUpdated each.
        assertThat(jdbc.queryForList("select aggregate_id from outbox_events where event_type = 'BalanceUpdated' "
                        + "and payload -> 'payload' ->> 'referenceId' = ?", String.class, ids[0].toString()))
                .containsExactlyInAnyOrder(buyer.accountId().toString(), seller.accountId().toString());

        // The relay publishes them; the notification consumer turns them into notifications.
        await().atMost(WAIT).untilAsserted(() -> {
            assertThat(unpublished(ids[0])).isZero();
            assertThat(notifications(ids[0])).isEqualTo(1);
            assertThat(notifications(ids[1])).isEqualTo(1);
        });
        List<Map> mine = (List<Map>) get(buyer, "/api/v1/notifications").getBody().get("content");
        assertThat(mine).hasSize(1);
        assertThat(mine.getFirst()).containsEntry("type", "ORDER_FILLED").containsEntry("read", false);
        assertThat((String) mine.getFirst().get("message")).contains("Buy 10 BRITANNIA", "INR 100.00");
        assertThat(get(buyer, "/api/v1/notifications/unread-count").getBody()).containsEntry("unread", 1);
        // The seller's notification is not visible to the buyer, and vice versa.
        assertThat((List<Map>) get(seller, "/api/v1/notifications").getBody().get("content"))
                .extracting(n -> n.get("orderId")).containsExactly(ids[1].toString());
    }

    @Test
    void aRolledBackTransactionLeavesNoEventBehind() {
        UUID aggregate = UUID.randomUUID();
        try {
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                outbox.append(EventType.ORDER_PLACED, "ORDER", aggregate.toString(), "k", Map.of("x", 1));
                throw new IllegalStateException("business failure after the event was written");
            });
        } catch (IllegalStateException expected) {
            // the transaction rolled back
        }
        assertThat(outboxTypes(aggregate)).isEmpty();
    }

    // ------------------------------------------------------------------ idempotent consumers

    @Test
    void duplicateDeliveriesOfAnEventCreateOnlyOneNotification() {
        TestUser seller = newUser();
        TestUser buyer = newUser();
        UUID[] first = trade(seller, buyer, "HEROMOTOCO");
        await().atMost(WAIT).until(() -> notifications(first[0]) == 1);
        double duplicatesBefore = consumed("duplicate");

        // Deliver the very same OrderFilled event twice more (as after a crash before the offset commit).
        String filled = jdbc.queryForObject("select payload::text from outbox_events where aggregate_id = ? "
                + "and event_type = 'OrderFilled'", String.class, first[0].toString());
        kafka.send(Topics.ORDERS, buyer.accountId().toString(), filled).join();
        kafka.send(Topics.ORDERS, buyer.accountId().toString(), filled).join();
        // A later event with the same key lands on the same partition, so once it is processed the duplicates
        // before it have been processed too.
        UUID[] second = trade(seller, buyer, "HEROMOTOCO");
        await().atMost(WAIT).until(() -> notifications(second[0]) == 1);

        assertThat(notifications(first[0])).isEqualTo(1);
        assertThat(consumed("duplicate") - duplicatesBefore).isGreaterThanOrEqualTo(2);
    }

    @Test
    void aStoppedConsumerCatchesUpAfterRestartExactlyOnce() {
        TestUser seller = newUser();
        TestUser buyer = newUser();
        var container = listeners.getListenerContainer("notifications");
        container.stop();
        try {
            UUID[] ids = trade(seller, buyer, "DIVISLAB");
            await().atMost(WAIT).until(() -> unpublished(ids[0]) == 0); // in Kafka, but nobody is consuming
            assertThat(notifications(ids[0])).isZero();

            container.start();
            await().atMost(WAIT).until(() -> notifications(ids[0]) == 1 && notifications(ids[1]) == 1);
        } finally {
            if (!container.isRunning()) {
                container.start();
            }
        }
    }

    @Test
    void eventsWaitInTheOutboxWhileTheRelayIsStoppedAndAreDeliveredAfterwards() {
        TestUser seller = newUser();
        TestUser buyer = newUser();
        relay.stop();
        UUID[] ids;
        try {
            ids = trade(seller, buyer, "APOLLOHOSP");
            assertThat(unpublished(ids[0])).isEqualTo(3); // committed with the order, not yet in Kafka
            Map health = http.getForEntity("/actuator/health/outbox", Map.class).getBody();
            assertThat(num(((Map) health.get("details")).get("pendingEvents"))).isPositive();
            assertThat(notifications(ids[0])).isZero();
        } finally {
            relay.start();
        }
        UUID buyOrder = ids[0];
        await().atMost(WAIT).until(() -> unpublished(buyOrder) == 0 && notifications(buyOrder) == 1);
    }

    // ------------------------------------------------------------------ retries and dead letters

    @Test
    void poisonMessagesGoToTheDeadLetterTopicAndDoNotBlockTheConsumer() {
        String marker = UUID.randomUUID().toString();
        String key = "poison-" + marker;
        String notJson = "not json " + marker;
        String unknownVersion = codec.toJson(codec.envelope(EventType.ORDER_FILLED, "ORDER", marker, Map.of(
                "orderId", UUID.randomUUID(), "accountId", UUID.randomUUID(), "marker", marker), Instant.now()))
                .replace("\"eventVersion\":1", "\"eventVersion\":99");

        try (Consumer<String, String> dlt = consumerFactory.createConsumer("dlt-reader-" + marker, "it")) {
            dlt.subscribe(List.of(Topics.deadLetter(Topics.ORDERS)));
            kafka.send(new ProducerRecord<>(Topics.ORDERS, key, notJson)).join();
            kafka.send(new ProducerRecord<>(Topics.ORDERS, key, unknownVersion)).join();

            List<ConsumerRecord<String, String>> found = new ArrayList<>();
            await().atMost(WAIT).until(() -> {
                dlt.poll(Duration.ofMillis(500)).forEach(r -> {
                    if (r.value().contains(marker)) {
                        found.add(r);
                    }
                });
                return found.size() == 2;
            });
            assertThat(found).extracting(ConsumerRecord::value).containsExactlyInAnyOrder(notJson, unknownVersion);
            assertThat(new String(found.getFirst().headers().lastHeader("kafka_dlt-exception-fqcn").value()))
                    .isNotBlank();
        }

        // The consumer moved on: a normal event after the poison ones is still processed.
        TestUser seller = newUser();
        TestUser buyer = newUser();
        UUID[] ids = trade(seller, buyer, "INDUSINDBK");
        await().atMost(WAIT).until(() -> notifications(ids[0]) == 1);
    }

    // ------------------------------------------------------------------ Redis

    @Test
    void simulatedPricesFlowThroughKafkaIntoTheRedisCache() {
        Instant before = Instant.now().minusSeconds(1);
        simulator.tick();
        await().atMost(WAIT).untilAsserted(() -> {
            var cached = prices.get("TATACONSUM");
            assertThat(cached).isPresent(); // an assertion (not an exception), so Awaitility keeps waiting
            CachedPrice p = cached.get();
            assertThat(p.timestamp()).isAfter(before);
            assertThat(p.source()).isEqualTo("SIMULATED DATA");
            assertThat(p.lastPrice()).isPositive();
        });
    }

    @Test
    void theRedisPriceCacheNeverGoesBackInTime() {
        String symbol = "TEST-" + UUID.randomUUID().toString().substring(0, 8);
        Instant t = Instant.parse("2026-11-29T10:00:00Z");
        assertThat(prices.putIfNewer(new CachedPrice(symbol, new BigDecimal("101"), null, null, null, "S", t))).isTrue();
        assertThat(prices.putIfNewer(new CachedPrice(symbol, new BigDecimal("99"), null, null, null, "S",
                t.minusSeconds(1)))).isFalse(); // late
        assertThat(prices.putIfNewer(new CachedPrice(symbol, new BigDecimal("98"), null, null, null, "S", t)))
                .isFalse(); // duplicate timestamp
        assertThat(prices.get(symbol).orElseThrow().lastPrice()).isEqualByComparingTo("101");
    }

    @Test
    void rateLimitsAreSharedInRedisAndRefill() {
        RateLimiter.Policy policy = new RateLimiter.Policy("it-" + UUID.randomUUID(), 3, 0.5);
        for (int i = 0; i < 3; i++) {
            assertThat(limiter.tryTake(policy, "alice").allowed()).isTrue();
        }
        RateLimiter.Decision denied = limiter.tryTake(policy, "alice");
        assertThat(denied.allowed()).isFalse();
        assertThat(denied.retryAfterMillis()).isBetween(1L, 2000L); // one token every 2 s
        assertThat(limiter.tryTake(policy, "bob").allowed()).as("separate bucket per subject").isTrue();
    }

    @Test
    void theRateLimitFilterAnswers429OnceTheBucketIsEmpty() throws Exception {
        RateLimitProperties tiny = new RateLimitProperties(true, new RateLimitProperties.Limit(2, 0.01),
                new RateLimitProperties.Limit(2, 0.01));
        RateLimitFilter filter = new RateLimitFilter(limiter, tiny, new ObjectMapper().findAndRegisterModules(),
                new SimpleMeterRegistry());
        String user = "it-user-" + UUID.randomUUID();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(
                Jwt.withTokenValue("t").header("alg", "HS256").subject(user).build()));
        try {
            int[] statuses = new int[3];
            for (int i = 0; i < 3; i++) {
                MockHttpServletResponse response = new MockHttpServletResponse();
                filter.doFilter(new MockHttpServletRequest("POST", "/api/v1/orders"), response, new MockFilterChain());
                statuses[i] = response.getStatus();
            }
            assertThat(statuses).containsExactly(200, 200, 429);
        } finally {
            SecurityContextHolder.clearContext();
        }
        // And the real filter is wired into the HTTP chain.
        ResponseEntity<Map> placed = place(newUser(), UUID.randomUUID().toString(),
                limitBody("BAJAJFINSV", "BUY", 1, "1.00"));
        assertThat(placed.getHeaders().getFirst("RateLimit-Remaining")).isNotNull();
    }

    @Test
    void instrumentMasterDataIsCachedInRedis() {
        String key = "exchangepro:cache:v2:instrument::BAJAJFINSV";
        redis.delete(key);
        var first = instruments.getBySymbol("bajajfinsv");
        assertThat(redis.hasKey(key)).isTrue();
        assertThat(redis.getExpire(key)).isPositive();
        assertThat(instruments.getBySymbol("BAJAJFINSV")).isEqualTo(first);
    }

    // ------------------------------------------------------------------ monitoring

    @Test
    void healthReportsKafkaRedisAndTheOutbox() {
        Map components = (Map) http.getForEntity("/actuator/health", Map.class).getBody().get("components");
        assertThat(((Map) components.get("kafka")).get("status")).isEqualTo("UP");
        assertThat(((Map) components.get("redis")).get("status")).isEqualTo("UP");
        assertThat(((Map) components.get("outbox")).get("status")).isEqualTo("UP");
    }

    @Test
    void metricsAreForAdministratorsOnly() {
        String path = "/actuator/metrics/exchangepro.outbox.published";
        assertThat(http.getForEntity(path, Map.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(get(newUser(), path).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(adminToken());
        ResponseEntity<Map> r = http.exchange(path, HttpMethod.GET, new HttpEntity<>(h), Map.class);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(r.getBody().get("name")).isEqualTo("exchangepro.outbox.published");
    }
}
