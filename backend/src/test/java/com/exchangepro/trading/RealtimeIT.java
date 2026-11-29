package com.exchangepro.trading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.exchangepro.realtime.OrderBookBroadcaster;
import com.exchangepro.realtime.WebSocketSessionRegistry;
import com.exchangepro.support.StompTestClient;
import com.exchangepro.support.StompTestClient.Connection;
import io.zonky.test.db.AutoConfigureEmbeddedDatabase;
import io.zonky.test.db.AutoConfigureEmbeddedDatabase.DatabaseProvider;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.ActiveProfiles;

/**
 * Phase 8: authenticated WebSockets, real-time private and public pushes, isolation between users, connection
 * management. Real browsers' protocol (STOMP over WebSocket), real Kafka for the event-driven pushes.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureEmbeddedDatabase(provider = DatabaseProvider.ZONKY)
@Import(com.exchangepro.support.TestInfrastructure.class)
@ActiveProfiles("test")
@SuppressWarnings({"unchecked", "rawtypes"})
class RealtimeIT extends TradingItSupport {

    private static final String SYMBOL = "TATACONSUM";
    private static final Duration WAIT = Duration.ofSeconds(30);

    @LocalServerPort private int port;
    @Autowired private JwtEncoder jwtEncoder;
    @Autowired private WebSocketSessionRegistry sessions;
    @Autowired private OrderBookBroadcaster books;
    @Autowired private org.springframework.kafka.config.KafkaListenerEndpointRegistry listeners;

    /** The push relay reads only NEW events: wait until it has joined Kafka before producing any. */
    @org.junit.jupiter.api.BeforeEach
    void relayIsListening() {
        await().atMost(Duration.ofSeconds(60)).until(() -> {
            var container = listeners.getListenerContainer("realtime");
            return container != null && container.getAssignedPartitions() != null
                    && !container.getAssignedPartitions().isEmpty();
        });
    }

    /** A signed-in user with the three private queues subscribed. */
    private record Live(TestUser user, Connection ws, BlockingQueue<Map<String, Object>> orders,
                        BlockingQueue<Map<String, Object>> fills, BlockingQueue<Map<String, Object>> balance) {}

    private Live live(TestUser user) throws Exception {
        Connection ws = StompTestClient.connect(port, user.token());
        Live l = new Live(user, ws, ws.subscribe("/user/queue/orders"), ws.subscribe("/user/queue/trades"),
                ws.subscribe("/user/queue/balance"));
        Thread.sleep(300); // let the SUBSCRIBE frames reach the broker
        return l;
    }

    private static List<Map<String, Object>> drain(BlockingQueue<Map<String, Object>> q) {
        List<Map<String, Object>> all = new ArrayList<>();
        q.drainTo(all);
        return all;
    }

    private String token(UUID userId, Instant expiresAt) {
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer("exchange-pro").subject(userId.toString())
                .issuedAt(Instant.now().minusSeconds(1)).expiresAt(expiresAt).claim("roles", List.of("USER")).build();
        return jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    // ------------------------------------------------------------------ authentication

    @Test
    void connectionsWithoutAValidAccessTokenAreRefused() throws Exception {
        assertThatThrownBy(() -> StompTestClient.connect(port, null)).isInstanceOf(Exception.class);
        assertThatThrownBy(() -> StompTestClient.connect(port, "not-a-jwt")).isInstanceOf(Exception.class);
        TestUser user = newUser();
        assertThatThrownBy(() -> StompTestClient.connect(port, token(user.userId(), Instant.now().minusSeconds(3600))))
                .as("expired token").isInstanceOf(Exception.class);
        assertThatThrownBy(() -> StompTestClient.connect(port, user.token(), "https://evil.example"))
                .as("foreign origin").isInstanceOf(Exception.class);

        Connection ok = StompTestClient.connect(port, user.token());
        assertThat(ok.session().isConnected()).isTrue();
        ok.disconnect();
    }

    @Test
    void aConnectionIsClosedWhenItsAccessTokenExpires() throws Exception {
        TestUser user = newUser();
        Connection ws = StompTestClient.connect(port, token(user.userId(), Instant.now().plusSeconds(2)));
        assertThat(ws.session().isConnected()).isTrue();

        await().atMost(WAIT).pollDelay(Duration.ofMillis(2500)).until(() -> {
            sessions.closeExpired();
            return !ws.session().isConnected();
        });
    }

    @Test
    void eachUserMayOpenOnlyALimitedNumberOfConnections() throws Exception {
        TestUser user = newUser();
        List<Connection> open = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            open.add(StompTestClient.connect(port, user.token()));
        }
        assertThatThrownBy(() -> StompTestClient.connect(port, user.token())).isInstanceOf(Exception.class);
        open.getFirst().disconnect();
        await().atMost(WAIT).untilAsserted(() -> {
            Connection again = StompTestClient.connect(port, user.token()); // a slot is free again
            open.add(again);
        });
        open.forEach(Connection::disconnect);
    }

    // ------------------------------------------------------------------ authorization

    @Test
    void clientsCannotSubscribeToOtherUsersQueuesOrSendMessages() throws Exception {
        TestUser victim = newUser();
        TestUser attacker = newUser();

        Connection direct = StompTestClient.connect(port, attacker.token());
        direct.subscribe("/user/" + victim.accountId() + "/queue/orders"); // someone else's user destination
        assertThat(direct.closed().get(10, TimeUnit.SECONDS)).contains("Subscription not allowed");

        Connection raw = StompTestClient.connect(port, attacker.token());
        raw.subscribe("/queue/orders-user" + UUID.randomUUID()); // a broker queue name, bypassing /user
        assertThat(raw.closed().get(10, TimeUnit.SECONDS)).contains("Subscription not allowed");

        Connection sender = StompTestClient.connect(port, attacker.token());
        sender.session().send("/topic/market/trades/" + SYMBOL, Map.of("price", "1.00"));
        assertThat(sender.closed().get(10, TimeUnit.SECONDS)).contains("may not send");
    }

    // ------------------------------------------------------------------ real-time, multi-user

    @Test
    void simultaneousTradersEachReceiveTheirOwnUpdatesAndNothingElse() throws Exception {
        int pairs = 3;
        List<Live> sellers = new ArrayList<>();
        List<Live> buyers = new ArrayList<>();
        for (int i = 0; i < pairs; i++) {
            TestUser s = newUser();
            giveShares(s, SYMBOL, 10, "900.00");
            sellers.add(live(s));
            buyers.add(live(newUser()));
        }
        Connection observer = StompTestClient.connect(port, newUser().token());
        BlockingQueue<Map<String, Object>> tape = observer.subscribe("/topic/market/trades/" + SYMBOL);
        Thread.sleep(300);

        // Everyone at once: sellers post asks (distinct prices), then buyers lift them.
        ExecutorService pool = Executors.newFixedThreadPool(pairs * 2);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Map>> sells = new ArrayList<>();
        for (int i = 0; i < pairs; i++) {
            Live s = sellers.get(i);
            String price = (950 + i) + ".00";
            sells.add(pool.submit(() -> {
                go.await();
                return limit(s.user(), SYMBOL, "SELL", 5, price);
            }));
        }
        go.countDown();
        for (Future<Map> f : sells) {
            assertThat(f.get(60, TimeUnit.SECONDS).get("status")).isEqualTo("OPEN");
        }
        CountDownLatch go2 = new CountDownLatch(1);
        List<Future<Map>> buys = new ArrayList<>();
        for (int i = 0; i < pairs; i++) {
            Live b = buyers.get(i);
            String price = (950 + i) + ".00";
            buys.add(pool.submit(() -> {
                go2.await();
                return limit(b.user(), SYMBOL, "BUY", 5, price); // crosses at least the cheapest ask
            }));
        }
        go2.countDown();
        Set<Object> buyOrderIds = new HashSet<>();
        for (Future<Map> f : buys) {
            buyOrderIds.add(f.get(60, TimeUnit.SECONDS).get("orderId"));
        }
        pool.shutdown();

        // Every user receives updates for THEIR OWN orders, and only for those.
        for (Live l : concat(sellers, buyers)) {
            Set<Object> mine = myOrderIds(l.user());
            await().atMost(WAIT).until(() -> !l.orders().isEmpty());
            Thread.sleep(500);
            List<Map<String, Object>> updates = drain(l.orders());
            assertThat(updates).allSatisfy(u -> {
                assertThat(u).containsEntry("type", "ORDER").containsEntry("version", 1);
                assertThat(mine).contains(((Map) u.get("order")).get("orderId"));
                assertThat(((Map) u.get("order")).get("accountId")).isEqualTo(l.user().accountId().toString());
            });
            List<Map<String, Object>> fills = drain(l.fills());
            assertThat(fills).allSatisfy(f -> assertThat(mine).contains(f.get("orderId")));
        }

        // Every trade is on the public tape, without any order or account ids.
        long executed = buyers.stream().mapToLong(b -> tradesOf(b.user())).sum();
        assertThat(executed).isPositive();
        await().atMost(WAIT).until(() -> tape.size() >= executed);
        assertThat(drain(tape)).allSatisfy(t -> assertThat(t)
                .containsKeys("tradeId", "price", "quantity", "takerSide")
                .doesNotContainKeys("buyAccountId", "sellAccountId", "buyOrderId", "sellOrderId", "accountId"));

        // A buyer that executed got a TAKER fill and its new balance pushed.
        Live firstBuyer = buyers.getFirst();
        if (tradesOf(firstBuyer.user()) > 0) {
            await().atMost(WAIT).until(() -> !firstBuyer.balance().isEmpty());
            Map<String, Object> balance = firstBuyer.balance().poll();
            assertThat(balance).containsEntry("type", "BALANCE").containsKeys("availableBalance", "reservedBalance");
        }
        observer.disconnect();
        concat(sellers, buyers).forEach(l -> l.ws().disconnect());
    }

    @Test
    void orderBookChangesArePushedToSubscribers() throws Exception {
        TestUser trader = newUser();
        Connection ws = StompTestClient.connect(port, trader.token());
        BlockingQueue<Map<String, Object>> book = ws.subscribe("/topic/market/orderbook/" + SYMBOL);
        Thread.sleep(300);

        limit(trader, SYMBOL, "BUY", 3, "101.25");
        books.flush();

        await().atMost(WAIT).until(() -> {
            Map<String, Object> msg = book.peek();
            if (msg == null) {
                books.flush();
                return false;
            }
            List<Map> bids = (List<Map>) ((Map) msg.get("book")).get("bids");
            if (bids.stream().noneMatch(l -> money(l.get("price")).compareTo(new java.math.BigDecimal("101.25")) == 0)) {
                book.poll();
                return false;
            }
            return true;
        });
        Map<String, Object> msg = book.poll();
        assertThat(msg).containsEntry("type", "ORDER_BOOK");
        assertThat(msg.toString()).doesNotContain(trader.accountId().toString());
        ws.disconnect();
    }

    // ------------------------------------------------------------------ helpers

    private Set<Object> myOrderIds(TestUser u) {
        List<Map> content = (List<Map>) get(u, "/api/v1/orders?size=100").getBody().get("content");
        Set<Object> ids = new HashSet<>();
        content.forEach(o -> ids.add(o.get("orderId")));
        return ids;
    }

    private long tradesOf(TestUser u) {
        return trades(u, "&symbol=" + SYMBOL).size();
    }

    private static List<Live> concat(List<Live> a, List<Live> b) {
        List<Live> all = new ArrayList<>(a);
        all.addAll(b);
        return all;
    }
}
