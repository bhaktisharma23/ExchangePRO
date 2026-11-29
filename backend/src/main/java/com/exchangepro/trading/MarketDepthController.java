package com.exchangepro.trading;

import com.exchangepro.common.error.ErrorCode;
import com.exchangepro.common.error.ExchangeProException;
import com.exchangepro.common.error.ResourceNotFoundException;
import com.exchangepro.instrument.InstrumentService;
import com.exchangepro.trade.PublicTradeResponse;
import com.exchangepro.trade.TradeService;
import com.exchangepro.trading.MarketDepthService.OrderBookResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public market depth: the aggregated order book and the latest executions of an instrument. Shows prices,
 * quantities and order counts only, never who placed an order. (Live updates: WebSocket, see realtime.)
 */
@RestController
@RequestMapping("/api/v1/market")
@Tag(name = "Market data")
@SecurityRequirement(name = "bearerAuth")
@Validated
public class MarketDepthController {

    private final MarketDepthService depth;
    private final TradeService trades;

    public MarketDepthController(MarketDepthService depth, TradeService trades) {
        this.depth = depth;
        this.trades = trades;
    }

    @GetMapping("/orderbook/{symbol}")
    @Operation(summary = "Aggregated order book (price levels) of an instrument")
    public OrderBookResponse orderBook(@PathVariable String symbol,
                                       @RequestParam(defaultValue = "10") @Min(1) @Max(50) int depth) {
        String s = InstrumentService.normalizeSymbol(symbol);
        if (!this.depth.supports(s)) {
            throw new ResourceNotFoundException("Instrument", s);
        }
        try {
            return this.depth.snapshot(s, depth).get(5, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (ExecutionException | TimeoutException ex) {
            throw unavailable();
        }
    }

    @GetMapping("/trades/{symbol}")
    @Operation(summary = "Latest executions of an instrument, newest first (anonymous)")
    public List<PublicTradeResponse> recentTrades(@PathVariable String symbol,
                                                  @RequestParam(defaultValue = "30") @Min(1) @Max(100) int limit) {
        String s = InstrumentService.normalizeSymbol(symbol);
        if (!depth.supports(s)) {
            throw new ResourceNotFoundException("Instrument", s);
        }
        return trades.recent(s, limit);
    }

    private static ExchangeProException unavailable() {
        return new ExchangeProException(ErrorCode.TRADING_UNAVAILABLE, "Order book is temporarily unavailable");
    }
}
