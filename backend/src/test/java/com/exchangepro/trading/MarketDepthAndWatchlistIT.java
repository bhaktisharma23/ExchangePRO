package com.exchangepro.trading;

import static org.assertj.core.api.Assertions.assertThat;

import io.zonky.test.db.AutoConfigureEmbeddedDatabase;
import io.zonky.test.db.AutoConfigureEmbeddedDatabase.DatabaseProvider;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.util.UriComponentsBuilder;

/** Phase 7 endpoints for the trading terminal: order book, recent trades, watchlist. Uses M&M (URL-encoded). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureEmbeddedDatabase(provider = DatabaseProvider.ZONKY)
@Import(com.exchangepro.support.TestInfrastructure.class)
@ActiveProfiles("test")
@SuppressWarnings({"unchecked", "rawtypes"})
class MarketDepthAndWatchlistIT extends TradingItSupport {

    private static URI uri(String template, Object... vars) {
        return UriComponentsBuilder.fromPath(template).buildAndExpand(vars).encode().toUri();
    }

    private <T> ResponseEntity<T> call(TestUser user, HttpMethod method, URI uri, Class<T> type) {
        return http.exchange(uri, method, new HttpEntity<>(headers(user)), type);
    }

    @Test
    void orderBookAggregatesLevelsWithoutRevealingOwnersAndRecentTradesAreAnonymous() {
        TestUser a = newUser();
        TestUser b = newUser();
        TestUser buyer = newUser();
        giveShares(a, "M&M", 100, "100.00");
        giveShares(b, "M&M", 100, "100.00");
        limit(a, "M&M", "SELL", 10, "101.00");
        limit(b, "M&M", "SELL", 5, "101.00");
        limit(a, "M&M", "SELL", 7, "102.50");
        limit(buyer, "M&M", "BUY", 4, "99.00");

        Map book = call(buyer, HttpMethod.GET, uri("/api/v1/market/orderbook/{s}", "M&M"), Map.class).getBody();
        assertThat(book.get("symbol")).isEqualTo("M&M");
        assertThat(money(book.get("bestBid"))).isEqualByComparingTo("99");
        assertThat(money(book.get("bestAsk"))).isEqualByComparingTo("101");
        assertThat(money(book.get("spread"))).isEqualByComparingTo("2");
        List<Map> asks = (List<Map>) book.get("asks");
        assertThat(asks).hasSize(2);
        assertThat(asks.getFirst()).containsEntry("quantity", 15).containsEntry("orders", 2); // 10 + 5 at 101
        assertThat(book.toString()).doesNotContain(a.accountId().toString(), b.accountId().toString());

        market(buyer, "M&M", "BUY", 12); // 10 from a, then 2 from b, both at 101
        List<Map> trades = call(buyer, HttpMethod.GET, UriComponentsBuilder.fromPath("/api/v1/market/trades/{s}").queryParam("limit", 5).buildAndExpand("M&M").encode().toUri(), List.class)
                .getBody();
        assertThat(trades).hasSize(2);
        assertThat(trades).extracting(t -> t.get("quantity")).containsExactly(2, 10); // newest first
        assertThat(trades.getFirst()).containsEntry("takerSide", "BUY")
                .containsOnlyKeys("tradeId", "symbol", "price", "quantity", "takerSide", "executedAt");

        assertThat(call(buyer, HttpMethod.GET, uri("/api/v1/market/orderbook/{s}", "NOPE"), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(http.getForEntity(uri("/api/v1/market/orderbook/{s}", "M&M"), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void watchlistAddIsIdempotentRemoveWorksAndListsArePrivate() {
        TestUser alice = newUser();
        TestUser bob = newUser();

        assertThat(call(alice, HttpMethod.GET, uri("/api/v1/watchlist"), List.class).getBody()).isEmpty();
        call(alice, HttpMethod.PUT, uri("/api/v1/watchlist/{s}", "tcs"), List.class);
        call(alice, HttpMethod.PUT, uri("/api/v1/watchlist/{s}", "M&M"), List.class);
        List<Map> list = call(alice, HttpMethod.PUT, uri("/api/v1/watchlist/{s}", "TCS"), List.class).getBody();
        assertThat(list).extracting(i -> i.get("symbol")).containsExactly("TCS", "M&M"); // TCS only once

        assertThat(call(bob, HttpMethod.GET, uri("/api/v1/watchlist"), List.class).getBody()).isEmpty();

        List<Map> after = call(alice, HttpMethod.DELETE, uri("/api/v1/watchlist/{s}", "TCS"), List.class).getBody();
        assertThat(after).extracting(i -> i.get("symbol")).containsExactly("M&M");
        assertThat(call(alice, HttpMethod.PUT, uri("/api/v1/watchlist/{s}", "NOSUCH"), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }
}
