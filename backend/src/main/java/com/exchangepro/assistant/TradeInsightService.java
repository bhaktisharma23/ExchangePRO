package com.exchangepro.assistant;

import com.exchangepro.account.AccountService;
import com.exchangepro.assistant.TradeInsightRules.Facts;
import com.exchangepro.assistant.TradeInsightRules.Personal;
import com.exchangepro.common.error.ErrorCode;
import com.exchangepro.common.error.ExchangeProException;
import com.exchangepro.instrument.InstrumentDefinition;
import com.exchangepro.instrument.InstrumentService;
import com.exchangepro.marketdata.CandleResponse;
import com.exchangepro.marketdata.MarketDataService;
import com.exchangepro.marketdata.MarketResponses.QuoteEnvelope;
import com.exchangepro.marketdata.QuoteResponse;
import com.exchangepro.marketdata.Timeframe;
import com.exchangepro.matching.OrderType;
import com.exchangepro.orderbook.Side;
import com.exchangepro.portfolio.PortfolioResponse;
import com.exchangepro.portfolio.PortfolioResponse.Holding;
import com.exchangepro.portfolio.PortfolioService;
import com.exchangepro.trading.MarketDepthService;
import com.exchangepro.trading.MarketDepthService.OrderBookResponse;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Collects the facts for {@link TradeInsightRules}: price history, order book, and the user's own account. */
@Service
public class TradeInsightService {

    private static final Logger log = LoggerFactory.getLogger(TradeInsightService.class);
    /** One year of daily candles plus today's. */
    static final int HISTORY_DAYS = 366;
    static final long MAX_QUANTITY = 10_000_000L;

    private final InstrumentService instruments;
    private final MarketDataService marketData;
    private final MarketDepthService depth;
    private final AccountService accounts;
    private final PortfolioService portfolio;
    private final Clock clock;

    public TradeInsightService(InstrumentService instruments, MarketDataService marketData, MarketDepthService depth,
                               AccountService accounts, PortfolioService portfolio, Clock clock) {
        this.instruments = instruments;
        this.marketData = marketData;
        this.depth = depth;
        this.accounts = accounts;
        this.portfolio = portfolio;
        this.clock = clock;
    }

    /** Past-price statistics of one instrument (also used by the chat assistant). */
    public PriceStatistics statistics(String symbol, BigDecimal lastPrice) {
        List<CandleResponse> candles = marketData.candles(symbol, Timeframe.D1, HISTORY_DAYS).candles();
        return PriceStatistics.from(
                candles.stream().map(c -> new PriceStatistics.Day(c.close(), c.high(), c.low())).toList(),
                lastPrice);
    }

    public TradeInsight insight(UUID userId, String rawSymbol, Side side, OrderType type, long quantity,
                                BigDecimal limitPrice) {
        if (quantity < 1 || quantity > MAX_QUANTITY) {
            throw new ExchangeProException(ErrorCode.VALIDATION_FAILED,
                    "quantity must be between 1 and " + MAX_QUANTITY);
        }
        if (type == OrderType.LIMIT && (limitPrice == null || limitPrice.signum() <= 0)) {
            throw new ExchangeProException(ErrorCode.VALIDATION_FAILED, "A LIMIT order needs a positive limitPrice");
        }
        InstrumentDefinition def = instruments.getDefinition(rawSymbol); // 404 for unknown symbols
        String symbol = def.symbol();
        QuoteEnvelope envelope = marketData.quote(symbol); // 503 if no price yet
        QuoteResponse quote = envelope.quote();

        BigDecimal bestBid = quote.bid();
        BigDecimal bestAsk = quote.ask();
        Optional<OrderBookResponse> book = bookTop(symbol);
        if (book.isPresent()) { // the real book decides executions; the quote's bid/ask is simulated
            bestBid = book.get().bestBid();
            bestAsk = book.get().bestAsk();
        }

        PriceStatistics stats = statistics(symbol, quote.lastPrice());
        Facts facts = new Facts(symbol, side, type, quantity, type == OrderType.LIMIT ? limitPrice : null,
                bestBid, bestAsk, quote.changePercent(), stats, personal(userId, symbol));
        TradeInsightRules.Result result = TradeInsightRules.evaluate(facts);

        String basis = "Based on " + stats.days() + " days of SIMULATED price history, the current order book"
                + (facts.personal() != null ? " and your own cash and holdings." : ".");
        return new TradeInsight(symbol, side, type, quantity, result.price(), result.orderValue(), result.pros(),
                result.cons(), stats, basis, envelope.source(), Instant.now(clock), TradeInsight.DISCLAIMER);
    }

    private Optional<OrderBookResponse> bookTop(String symbol) {
        if (!depth.supports(symbol)) {
            return Optional.empty();
        }
        try {
            return Optional.of(depth.snapshot(symbol, 1).get(2, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (Exception e) {
            log.debug("Order book of {} unavailable for the assistant: {}", symbol, e.toString());
            return Optional.empty();
        }
    }

    private Personal personal(UUID userId, String symbol) {
        if (accounts.findAccountIdForUser(userId).isEmpty()) {
            return null; // administrators have no trading account
        }
        PortfolioResponse p = portfolio.portfolio(userId);
        Holding h = p.holdings().stream().filter(x -> x.symbol().equals(symbol)).findFirst().orElse(null);
        BigDecimal holdingValue = h == null ? BigDecimal.ZERO
                : (h.marketValue() != null ? h.marketValue() : h.costBasis());
        BigDecimal equity = p.totalEquity() != null ? p.totalEquity()
                : p.availableCash().add(p.reservedCash()).add(p.investedCost());
        return new Personal(p.availableCash(), equity, h == null ? 0 : h.quantity(),
                h == null ? 0 : h.availableQuantity(), h == null ? null : h.averagePrice(), holdingValue);
    }
}
