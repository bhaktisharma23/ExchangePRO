package com.exchangepro.trading;

import com.exchangepro.matching.MatchingEngineService;
import com.exchangepro.orderbook.BookSnapshot;
import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.springframework.stereotype.Service;

/** Aggregated order-book views, for the REST endpoint and for WebSocket pushes. Never includes owners. */
@Service
public class MarketDepthService {

    private final MatchingEngineService engine;
    private final Clock clock;

    public MarketDepthService(MatchingEngineService engine, Clock clock) {
        this.engine = engine;
        this.clock = clock;
    }

    public record Level(@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal price, long quantity, int orders) {}

    /**
     * @param sequence engine sequence the snapshot reflects (taken on the engine thread, so it is consistent:
     *                 never half-way through a match). Clients use it to ignore an older snapshot that arrives late.
     */
    public record OrderBookResponse(String symbol, long sequence,
                                    @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal bestBid,
                                    @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal bestAsk,
                                    @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal spread,
                                    List<Level> bids, List<Level> asks, Instant asOf) {}

    public boolean supports(String symbol) {
        return engine.supports(symbol);
    }

    public CompletableFuture<OrderBookResponse> snapshot(String symbol, int depth) {
        return engine.snapshot(symbol, depth).thenApply(this::toResponse);
    }

    private OrderBookResponse toResponse(BookSnapshot book) {
        return new OrderBookResponse(book.symbol(), book.sequence(), book.bestBid(), book.bestAsk(), book.spread(),
                book.bids().stream().map(l -> new Level(l.price(), l.quantity(), l.orders())).toList(),
                book.asks().stream().map(l -> new Level(l.price(), l.quantity(), l.orders())).toList(),
                Instant.now(clock));
    }
}
