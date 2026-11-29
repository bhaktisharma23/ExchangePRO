package com.exchangepro.trading;

import com.exchangepro.account.AccountService;
import com.exchangepro.common.error.ErrorCode;
import com.exchangepro.common.error.ExchangeProException;
import com.exchangepro.common.error.ResourceNotFoundException;
import com.exchangepro.common.web.CorrelationIdFilter;
import com.exchangepro.instrument.InstrumentService;
import com.exchangepro.matching.InstrumentHaltedException;
import com.exchangepro.matching.InstrumentRules;
import com.exchangepro.matching.MatchingEngineBusyException;
import com.exchangepro.matching.MatchingEngineService;
import com.exchangepro.matching.OrderStatus;
import com.exchangepro.matching.OrderValidator;
import com.exchangepro.trading.OrderProcessor.CancelCommand;
import com.exchangepro.trading.OrderProcessor.PlaceCommand;
import com.exchangepro.trading.OrderProcessor.PlaceOutcome;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Entry point for placing, cancelling and reading orders.
 *
 * <p>This class runs on the caller's (HTTP) thread. It validates input, resolves the caller's account from the
 * access token, and then hands the real work to the instrument's single engine thread ({@link OrderProcessor}),
 * waiting for the result.
 *
 * <h2>Idempotency</h2>
 * Every placement carries a client-chosen {@code Idempotency-Key}. If a request times out or the connection
 * drops, the client can safely send it again with the same key: if the order was already placed, the original
 * order is returned (and nothing is placed twice). Reusing a key for a DIFFERENT order is refused.
 */
@Service
public class TradingService {

    private static final Logger log = LoggerFactory.getLogger(TradingService.class);
    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("^[A-Za-z0-9_-]{8,64}$");

    private final MatchingEngineService engine;
    private final OrderProcessor processor;
    private final OrderRepository orders;
    private final AccountService accounts;
    private final TradingProperties properties;
    private final InstrumentService instruments;
    private final io.micrometer.core.instrument.MeterRegistry meters;

    public TradingService(MatchingEngineService engine, OrderProcessor processor, OrderRepository orders,
                          AccountService accounts, TradingProperties properties, InstrumentService instruments,
                          io.micrometer.core.instrument.MeterRegistry meters) {
        this.instruments = instruments;
        this.meters = meters;
        this.engine = engine;
        this.processor = processor;
        this.orders = orders;
        this.accounts = accounts;
        this.properties = properties;
    }

    public record PlaceResult(OrderResponse order, boolean replayed) {}

    // ------------------------------------------------------------------ place

    /** Places an order for the user identified by the access token. */
    public PlaceResult placeOrder(UUID userId, String idempotencyKey, PlaceOrderRequest request) {
        return placeForAccount(accounts.accountIdForUser(userId), userId, idempotencyKey, request);
    }

    /** Places an order for a specific account (also used by the simulated market maker). */
    public PlaceResult placeForAccount(UUID accountId, UUID actorUserId, String idempotencyKey,
                                       PlaceOrderRequest request) {
        validateKey(idempotencyKey);
        String symbol = InstrumentService.normalizeSymbol(request.symbol());
        String fingerprint = fingerprint(symbol, request);

        // Fast path for retries: no need to queue behind other orders.
        var existing = orders.findByAccountIdAndIdempotencyKey(accountId, idempotencyKey);
        if (existing.isPresent()) {
            return replay(existing.get(), fingerprint);
        }

        InstrumentRules rules = engine.rules(symbol);
        if (rules == null) {
            throw new ResourceNotFoundException("Instrument", symbol);
        }
        PlaceCommand cmd = new PlaceCommand(UUID.randomUUID(), accountId, actorUserId, symbol, request.side(),
                request.type(), request.quantity(), request.limitPrice(), idempotencyKey, fingerprint);
        OrderValidator.validate(cmd.toEngineRequest(), rules).ifPresent(v -> {
            throw new ExchangeProException(ErrorCode.INVALID_ORDER, v.message()).with("reason", v.reason());
        });
        if (!instruments.isTradingEnabled(symbol)) {
            throw new ExchangeProException(ErrorCode.TRADING_HALTED,
                    "Trading in " + symbol + " is halted by an administrator. Open orders can still be cancelled.");
        }

        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        io.micrometer.core.instrument.Timer.Sample timing = io.micrometer.core.instrument.Timer.start(meters);
        try {
            PlaceOutcome outcome = await(engine.run(symbol, e -> withMdc(correlationId,
                    () -> processor.place(e, cmd))));
            // Placement latency (queueing + matching + settlement + commit) and outcome, for dashboards.
            timing.stop(meters.timer("exchangepro.orders.place", "status", outcome.order().status().name(),
                    "type", cmd.type().name()));
            return new PlaceResult(outcome.order(), outcome.replayed());
        } catch (DataIntegrityViolationException ex) {
            // Two requests with the same key raced on different instruments; the database let only one win.
            return orders.findByAccountIdAndIdempotencyKey(accountId, idempotencyKey)
                    .map(o -> replay(o, fingerprint))
                    .orElseThrow(() -> ex);
        }
    }

    private PlaceResult replay(TradingOrder existing, String fingerprint) {
        if (!existing.getRequestFingerprint().equals(fingerprint)) {
            throw new ExchangeProException(ErrorCode.IDEMPOTENCY_KEY_REUSED,
                    "This Idempotency-Key was already used for a different order");
        }
        return new PlaceResult(OrderResponse.from(existing), true);
    }

    // ------------------------------------------------------------------ cancel

    public OrderResponse cancelOrder(UUID userId, UUID orderId) {
        return cancelForAccount(accounts.accountIdForUser(userId), userId, orderId);
    }

    public OrderResponse cancelForAccount(UUID accountId, UUID actorUserId, UUID orderId) {
        // Another user's order gives the same 404 as a missing one: existence is not revealed.
        TradingOrder order = orders.findByIdAndAccountId(orderId, accountId)
                .orElseThrow(() -> new ResourceNotFoundException("Order", orderId));
        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        CancelCommand cmd = new CancelCommand(orderId, accountId, actorUserId);
        return await(engine.run(order.getSymbol(), e -> withMdc(correlationId, () -> processor.cancel(e, cmd))));
    }

    // ------------------------------------------------------------------ queries

    @Transactional(readOnly = true)
    public OrderResponse getOrder(UUID userId, UUID orderId) {
        UUID accountId = accounts.accountIdForUser(userId);
        return orders.findByIdAndAccountId(orderId, accountId).map(OrderResponse::from)
                .orElseThrow(() -> new ResourceNotFoundException("Order", orderId));
    }

    @Transactional(readOnly = true)
    public Page<OrderResponse> listOrders(UUID userId, String symbol, Collection<OrderStatus> statuses,
                                          Pageable pageable) {
        return listForAccount(accounts.accountIdForUser(userId), symbol, statuses, pageable);
    }

    @Transactional(readOnly = true)
    public Page<OrderResponse> listForAccount(UUID accountId, String symbol, Collection<OrderStatus> statuses,
                                              Pageable pageable) {
        Collection<OrderStatus> filter = statuses == null || statuses.isEmpty()
                ? EnumSet.allOf(OrderStatus.class) : statuses;
        String normalized = InstrumentService.normalizeSymbol(symbol);
        Page<TradingOrder> page = normalized == null || normalized.isEmpty()
                ? orders.findByAccountIdAndStatusIn(accountId, filter, pageable)
                : orders.findByAccountIdAndSymbolAndStatusIn(accountId, normalized, filter, pageable);
        return page.map(OrderResponse::from);
    }

    /** Open orders of an account in one instrument (used by the market maker to manage its quotes). */
    @Transactional(readOnly = true)
    public List<OrderResponse> openOrders(UUID accountId, String symbol) {
        return orders.findByAccountIdAndSymbolAndStatusIn(accountId, symbol, OrderRepository.OPEN).stream()
                .map(OrderResponse::from).toList();
    }

    /** Reconciliation: cash reserved by open BUY orders, per account. */
    @Transactional(readOnly = true)
    public Map<UUID, java.math.BigDecimal> reservedCashByAccount() {
        return orders.reservedCashByAccount(OrderRepository.OPEN).stream()
                .collect(java.util.stream.Collectors.toMap(OrderRepository.ReservedByAccount::getAccountId,
                        OrderRepository.ReservedByAccount::getTotal));
    }

    /** Reconciliation: shares locked by open SELL orders, keyed "accountId/SYMBOL". */
    @Transactional(readOnly = true)
    public Map<String, Long> reservedSharesByAccountAndSymbol() {
        return orders.reservedSharesByAccount(OrderRepository.OPEN, com.exchangepro.orderbook.Side.SELL).stream()
                .collect(java.util.stream.Collectors.toMap(r -> r.getAccountId() + "/" + r.getSymbol(),
                        OrderRepository.ReservedShares::getTotal));
    }

    // ------------------------------------------------------------------ helpers

    private <T> T await(CompletableFuture<T> future) {
        try {
            return future.get(properties.responseTimeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            // The command is still queued or running and may still complete: the client should retry with the
            // same Idempotency-Key to learn the outcome, never with a new key.
            throw new ExchangeProException(ErrorCode.TRADING_UNAVAILABLE,
                    "The order is taking longer than expected; retry with the same Idempotency-Key to get its status");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ExchangeProException(ErrorCode.TRADING_UNAVAILABLE, "Interrupted");
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof ExchangeProException domain) {
                throw domain;
            }
            if (cause instanceof DataIntegrityViolationException dive) {
                throw dive;
            }
            if (cause instanceof MatchingEngineBusyException) {
                throw new ExchangeProException(ErrorCode.TRADING_BUSY,
                        "Too many orders for this instrument right now; retry shortly with the same Idempotency-Key");
            }
            if (cause instanceof InstrumentHaltedException || cause instanceof IllegalStateException
                    && "Matching engine is not running".equals(cause.getMessage())) {
                throw new ExchangeProException(ErrorCode.TRADING_UNAVAILABLE, cause.getMessage());
            }
            log.error("Trading command failed; its transaction was rolled back and nothing was executed", cause);
            throw new ExchangeProException(ErrorCode.INTERNAL_ERROR,
                    "The order could not be processed. Nothing was executed and no funds were reserved.");
        }
    }

    /** Engine threads are shared, so the request's correlation id is set only for the duration of the task. */
    private static <T> T withMdc(String correlationId, Supplier<T> work) {
        if (correlationId == null) {
            return work.get();
        }
        MDC.put(CorrelationIdFilter.MDC_KEY, correlationId);
        try {
            return work.get();
        } finally {
            MDC.remove(CorrelationIdFilter.MDC_KEY);
        }
    }

    private static void validateKey(String key) {
        if (key == null || !IDEMPOTENCY_KEY.matcher(key).matches()) {
            throw new ExchangeProException(ErrorCode.VALIDATION_FAILED,
                    "Idempotency-Key header must be 8-64 characters: letters, digits, '-' or '_' (a UUID is ideal)");
        }
    }

    /** SHA-256 of the canonical request, to recognise "same key, different order". */
    static String fingerprint(String symbol, PlaceOrderRequest r) {
        String canonical = String.join("|", symbol, String.valueOf(r.side()), String.valueOf(r.type()),
                String.valueOf(r.quantity()),
                r.limitPrice() == null ? "-" : r.limitPrice().stripTrailingZeros().toPlainString());
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
