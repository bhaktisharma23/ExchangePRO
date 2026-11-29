package com.exchangepro.trading;

import static org.assertj.core.api.Assertions.assertThat;

import com.exchangepro.matching.MatchingEngineService;
import io.zonky.test.db.AutoConfigureEmbeddedDatabase;
import io.zonky.test.db.AutoConfigureEmbeddedDatabase.DatabaseProvider;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * Race conditions: many requests at the same moment must never double-spend, oversell or duplicate.
 * Requests are released together by a latch so they really do overlap.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureEmbeddedDatabase(provider = DatabaseProvider.ZONKY)
@org.springframework.context.annotation.Import(com.exchangepro.support.TestInfrastructure.class)
@ActiveProfiles("test")
@SuppressWarnings({"unchecked", "rawtypes"})
class TradingConcurrencyIT extends TradingItSupport {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MatchingEngineService matchingEngine;

    /** Runs all tasks at the same instant on separate threads and returns their results. */
    private static <T> List<T> simultaneously(List<Callable<T>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> task : tasks) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return task.call();
                }));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> f : futures) {
                results.add(f.get(5, TimeUnit.MINUTES));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentBuysAcrossInstrumentsCanNeverSpendTheSameMoneyTwice() throws Exception {
        TestUser buyer = newUser();
        // 20 orders of INR 10,000 each = INR 2,00,000 against INR 1,00,000, spread over 10 instruments, which run
        // on different engine threads: only the account row lock stops them from double spending.
        List<String> symbols = List.of("MARUTI", "SUNPHARMA", "TITAN", "BAJFINANCE", "ULTRACEMCO", "WIPRO",
                "NESTLEIND", "HCLTECH", "TATASTEEL", "POWERGRID");
        List<Callable<Map>> tasks = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            String symbol = symbols.get(i % symbols.size());
            tasks.add(() -> limit(buyer, symbol, "BUY", 10, "1000.00"));
        }
        List<Map> results = simultaneously(tasks);

        long open = results.stream().filter(r -> "OPEN".equals(r.get("status"))).count();
        long rejected = results.stream().filter(r -> "INSUFFICIENT_FUNDS".equals(r.get("rejectReason"))).count();
        assertThat(open).isEqualTo(10);
        assertThat(rejected).isEqualTo(10);
        assertBalances(buyer, "0", "100000");
        assertBooksBalance();

        results.stream().filter(r -> "OPEN".equals(r.get("status"))).forEach(r -> cancel(buyer, r.get("orderId")));
        assertBalances(buyer, "100000", "0");
    }

    @Test
    void concurrentSellsCanNeverSellTheSameSharesTwice() throws Exception {
        TestUser seller = newUser();
        giveShares(seller, "NTPC", 100, "100.00");
        List<Callable<Map>> tasks = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            tasks.add(() -> limit(seller, "NTPC", "SELL", 20, "500.00"));
        }
        List<Map> results = simultaneously(tasks);

        assertThat(results.stream().filter(r -> "OPEN".equals(r.get("status"))).count()).isEqualTo(5);
        assertThat(results.stream().filter(r -> "INSUFFICIENT_SHARES".equals(r.get("rejectReason"))).count())
                .isEqualTo(5);
        assertThat(positions.availableQuantity(seller.accountId(), "NTPC")).isZero();
        assertBooksBalance();
    }

    @Test
    void concurrentRetriesWithOneIdempotencyKeyCreateExactlyOneOrder() throws Exception {
        TestUser buyer = newUser();
        String key = UUID.randomUUID().toString();
        List<Callable<ResponseEntity<Map>>> tasks = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            tasks.add(() -> place(buyer, key, limitBody("ONGC", "BUY", 10, "100.00")));
        }
        List<ResponseEntity<Map>> results = simultaneously(tasks);

        assertThat(results).allSatisfy(r -> assertThat(r.getStatusCode().is2xxSuccessful()).isTrue());
        assertThat(results.stream().filter(r -> r.getStatusCode() == HttpStatus.CREATED).count()).isEqualTo(1);
        assertThat(results.stream().map(r -> r.getBody().get("orderId")).distinct().count()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from orders where account_id = ? and idempotency_key = ?",
                Long.class, buyer.accountId(), key)).isEqualTo(1);
        assertBalances(buyer, "99000", "1000");
    }

    @Test
    void oneKeyUsedForDifferentInstrumentsAtOnceStillCreatesOnlyOneOrder() throws Exception {
        TestUser buyer = newUser();
        String key = UUID.randomUUID().toString();
        List<String> symbols = List.of("ADANIENT", "ADANIPORTS", "JSWSTEEL", "COALINDIA");
        List<Callable<ResponseEntity<Map>>> tasks = new ArrayList<>();
        for (String s : symbols) {
            tasks.add(() -> place(buyer, key, limitBody(s, "BUY", 1, "100.00")));
        }
        List<ResponseEntity<Map>> results = simultaneously(tasks);

        assertThat(results.stream().filter(r -> r.getStatusCode() == HttpStatus.CREATED).count()).isEqualTo(1);
        assertThat(results.stream().filter(r -> r.getStatusCode() == HttpStatus.UNPROCESSABLE_ENTITY).count())
                .isEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from orders where account_id = ?", Long.class,
                buyer.accountId())).isEqualTo(1);
        assertBalances(buyer, "99900", "100");
        assertBooksBalance();
    }

    @Test
    void manyUsersTradingAtOnceConserveCashAndSharesAndKeepTheLedgerBalanced() throws Exception {
        List<String> symbols = List.of("TECHM", "DRREDDY", "CIPLA", "GRASIM");
        List<TestUser> users = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            TestUser u = newUser();
            symbols.forEach(s -> giveShares(u, s, 200, "100.00"));
            users.add(u);
        }

        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int i = 0; i < users.size(); i++) {
            TestUser u = users.get(i);
            long seed = 1000 + i;
            tasks.add(() -> {
                SplittableRandom random = new SplittableRandom(seed);
                List<Object> mine = new ArrayList<>();
                for (int n = 0; n < 50; n++) {
                    String symbol = symbols.get(random.nextInt(symbols.size()));
                    String side = random.nextBoolean() ? "BUY" : "SELL";
                    long qty = 1 + random.nextInt(30);
                    int roll = random.nextInt(10);
                    if (roll == 0 && !mine.isEmpty()) {
                        delete(u, "/api/v1/orders/" + mine.remove(random.nextInt(mine.size())));
                        continue;
                    }
                    Map o = roll < 3 ? market(u, symbol, side, qty)
                            : limit(u, symbol, side, qty, BigDecimal.valueOf(9_900 + random.nextInt(21) * 5L, 2)
                                    .toPlainString()); // 99.00 .. 100.00
                    mine.add(o.get("orderId"));
                }
                return mine.size();
            });
        }
        simultaneously(tasks);

        assertBooksBalance(); // consistent while orders are still open
        for (TestUser u : users) {
            List<Map> open = (List<Map>) get(u, "/api/v1/orders?status=OPEN,PARTIALLY_FILLED&size=100")
                    .getBody().get("content");
            open.forEach(o -> cancel(u, o.get("orderId")));
        }

        BigDecimal totalCash = BigDecimal.ZERO;
        for (TestUser u : users) {
            Map a = account(u);
            assertThat(money(a.get("reservedBalance"))).isEqualByComparingTo("0");
            assertThat(money(a.get("availableBalance")).signum()).isGreaterThanOrEqualTo(0);
            totalCash = totalCash.add(money(a.get("availableBalance")));
            // Each account's cash is explained by its own trades: start + sales - purchases.
            BigDecimal expected = new BigDecimal("100000");
            for (Map t : trades(u, "&size=100")) {
                BigDecimal value = money(t.get("value"));
                expected = "SELL".equals(t.get("side")) ? expected.add(value) : expected.subtract(value);
            }
            assertThat(money(a.get("availableBalance"))).isEqualByComparingTo(expected);
        }
        // Cash only moves between these users, and shares only between their positions.
        assertThat(totalCash).isEqualByComparingTo(BigDecimal.valueOf(100_000L * users.size()));
        // Only these users' positions: other tests (e.g. the market maker's inventory) share this database.
        String accountIds = String.join(",", users.stream().map(u -> "'" + u.accountId() + "'").toList());
        for (String s : symbols) {
            Long held = jdbc.queryForObject("select coalesce(sum(quantity), 0) from positions where symbol = ? "
                    + "and account_id in (" + accountIds + ")", Long.class, s);
            assertThat(held).as(s).isEqualTo(200L * users.size());
        }
        assertThat(jdbc.queryForObject("select count(*) from trades where symbol in ('TECHM','DRREDDY','CIPLA','GRASIM')",
                Long.class)).as("the scenario must really trade").isPositive();
        assertBooksBalance();
    }

    // ------------------------------------------------------------------ restart

    @Test
    void openOrdersSurviveAnEngineRestartWithTheirTimePriority() throws Exception {
        TestUser first = newUser();
        TestUser second = newUser();
        TestUser buyer = newUser();
        giveShares(first, "HINDALCO", 10, "50.00");
        giveShares(second, "HINDALCO", 10, "50.00");
        Map older = limit(first, "HINDALCO", "SELL", 10, "60.00");
        Map newer = limit(second, "HINDALCO", "SELL", 10, "60.00");

        // Restart: the in-memory books are thrown away and rebuilt from the database.
        matchingEngine.stop();
        matchingEngine.start();

        Map buy = limit(buyer, "HINDALCO", "BUY", 12, "60.00");
        assertThat(buy.get("status")).isEqualTo("FILLED");
        assertThat(get(first, "/api/v1/orders/" + older.get("orderId")).getBody().get("status")).isEqualTo("FILLED");
        Map newerNow = get(second, "/api/v1/orders/" + newer.get("orderId")).getBody();
        assertThat(newerNow.get("status")).isEqualTo("PARTIALLY_FILLED");
        assertThat(num(newerNow.get("openQuantity"))).isEqualTo(8);
        assertBooksBalance();
    }
}
