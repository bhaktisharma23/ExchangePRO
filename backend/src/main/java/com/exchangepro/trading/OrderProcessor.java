package com.exchangepro.trading;

import com.exchangepro.account.Account;
import com.exchangepro.account.AccountService;
import com.exchangepro.audit.AuditAction;
import com.exchangepro.audit.AuditService;
import com.exchangepro.common.error.ErrorCode;
import com.exchangepro.common.error.ExchangeProException;
import com.exchangepro.common.error.ResourceNotFoundException;
import com.exchangepro.common.money.Money;
import com.exchangepro.matching.CancelRequest;
import com.exchangepro.matching.CancelResult;
import com.exchangepro.matching.EngineEvent;
import com.exchangepro.matching.MatchResult;
import com.exchangepro.matching.MatchingEngine;
import com.exchangepro.matching.OrderRequest;
import com.exchangepro.matching.OrderStatus;
import com.exchangepro.matching.OrderType;
import com.exchangepro.matching.PreviewFill;
import com.exchangepro.matching.RejectReason;
import com.exchangepro.matching.Trade;
import com.exchangepro.orderbook.Side;
import com.exchangepro.portfolio.PositionService;
import com.exchangepro.trade.TradeService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs ON the instrument's matching-engine thread (see {@link TradingService}) and turns one order or cancel
 * into ONE database transaction:
 *
 * <pre>
 *  place:  idempotency check
 *          preview executions          (which counterparties? what does a market order cost?)
 *          lock all involved accounts  (sorted by id: no deadlocks)
 *          insert order
 *          reserve cash (BUY) / shares (SELL)   -- or reject: INSUFFICIENT_FUNDS / INSUFFICIENT_SHARES
 *          match in the engine
 *          settle every trade: cash (ledger), positions, both orders, trade record
 *          release whatever the order no longer needs
 *          save engine sequence, audit record
 *  COMMIT
 * </pre>
 *
 * <p>Why this is safe:
 * <ul>
 *   <li><b>No double spending:</b> available cash is checked and reserved while the account row is locked,
 *       so two concurrent orders cannot both use the same money.</li>
 *   <li><b>No overselling:</b> shares are reserved before matching; only unreserved shares can be offered.
 *       Positions of a symbol are only ever changed on this symbol's engine thread.</li>
 *   <li><b>All or nothing:</b> if anything throws, the whole transaction rolls back and
 *       {@code MatchingEngineService} rebuilds the in-memory book from the database, so memory and database
 *       cannot disagree.</li>
 *   <li><b>No duplicate settlement:</b> each trade is inserted once; the database rejects a second insert.</li>
 * </ul>
 */
@Component
class OrderProcessor {

    private final TransactionTemplate tx;
    private final OrderRepository orders;
    private final EngineStateRepository engineStates;
    private final AccountService accounts;
    private final PositionService positions;
    private final TradeService trades;
    private final AuditService audit;
    private final TradingEvents events;
    private final java.util.List<BookChangeListener> bookListeners;
    private final Clock clock;

    OrderProcessor(PlatformTransactionManager transactionManager, OrderRepository orders,
                   EngineStateRepository engineStates, AccountService accounts, PositionService positions,
                   TradeService trades, AuditService audit, TradingEvents events,
                   org.springframework.beans.factory.ObjectProvider<BookChangeListener> bookListeners, Clock clock) {
        this.tx = new TransactionTemplate(transactionManager);
        this.orders = orders;
        this.engineStates = engineStates;
        this.accounts = accounts;
        this.positions = positions;
        this.trades = trades;
        this.audit = audit;
        this.events = events;
        this.bookListeners = bookListeners.orderedStream().toList();
        this.clock = clock;
    }

    record PlaceCommand(UUID orderId, UUID accountId, UUID actorUserId, String symbol, Side side, OrderType type,
                        long quantity, BigDecimal limitPrice, String idempotencyKey, String fingerprint) {

        OrderRequest toEngineRequest() {
            return new OrderRequest(orderId, accountId, symbol, side, type, quantity, limitPrice);
        }
    }

    record PlaceOutcome(OrderResponse order, boolean replayed) {}

    // ================================================================== place

    PlaceOutcome place(MatchingEngine engine, PlaceCommand cmd) {
        PlaceOutcome outcome = placeInTransaction(engine, cmd);
        bookChanged(engine.symbol()); // only reached after a successful COMMIT
        return outcome;
    }

    /** Tells listeners (WebSocket book pushes) that a committed change touched this book. Never throws. */
    private void bookChanged(String symbol) {
        for (BookChangeListener l : bookListeners) {
            try {
                l.bookChanged(symbol);
            } catch (RuntimeException ignored) {
                // a push problem must never affect trading
            }
        }
    }

    private PlaceOutcome placeInTransaction(MatchingEngine engine, PlaceCommand cmd) {
        return tx.execute(status -> {
            var existing = orders.findByAccountIdAndIdempotencyKey(cmd.accountId(), cmd.idempotencyKey());
            if (existing.isPresent()) {
                return replay(existing.get(), cmd.fingerprint());
            }

            OrderRequest request = cmd.toEngineRequest();
            var preview = engine.preview(request);
            Set<UUID> involved = new LinkedHashSet<>();
            involved.add(cmd.accountId());
            preview.forEach(f -> involved.add(f.makerOwnerId()));
            Settlement s = new Settlement(engine.symbol(), accounts.lockForUpdate(involved));
            Map<UUID, BigDecimal[]> balancesBefore = TradingEvents.snapshot(s.lockedAccounts);

            TradingOrder order = TradingOrder.create(cmd.orderId(), cmd.accountId(), cmd.symbol(), cmd.side(),
                    cmd.type(), cmd.quantity(), cmd.limitPrice(), cmd.idempotencyKey(), cmd.fingerprint());
            orders.saveAndFlush(order); // a concurrent duplicate key fails HERE, before the engine is touched
            s.cache(order);
            events.placed(order);

            // ---- reserve
            Account owner = s.account(cmd.accountId());
            if (cmd.side() == Side.BUY) {
                BigDecimal required = cmd.type() == OrderType.LIMIT
                        ? Money.normalize(cmd.limitPrice().multiply(BigDecimal.valueOf(cmd.quantity())))
                        : Money.normalize(preview.stream().map(PreviewFill::notional)
                                .reduce(BigDecimal.ZERO, BigDecimal::add));
                if (owner.getAvailableBalance().compareTo(required) < 0) {
                    return rejectBeforeEngine(order, cmd, RejectReason.INSUFFICIENT_FUNDS, Map.of(
                            "required", required.toPlainString(),
                            "available", owner.getAvailableBalance().toPlainString()));
                }
                accounts.reserveFunds(owner, required, order.getId());
                order.addReservation(required);
            } else if (!positions.tryReserve(cmd.accountId(), cmd.symbol(), cmd.quantity())) {
                return rejectBeforeEngine(order, cmd, RejectReason.INSUFFICIENT_SHARES, Map.of(
                        "available", positions.availableQuantity(cmd.accountId(), cmd.symbol())));
            }

            // ---- match
            MatchResult result = engine.submit(request);
            if (result.status() == OrderStatus.REJECTED) {
                releaseEverything(order, owner, "order rejected");
                order.reject(result.rejectReason());
                events.fromEngine(result.events(), s::order);
                events.balances(s.lockedAccounts, balancesBefore, "ORDER_REJECTED", order.getId());
                finish(engine, order, cmd.actorUserId(), AuditAction.ORDER_REJECTED, result);
                return new PlaceOutcome(OrderResponse.from(order), false);
            }
            result.events().stream().filter(EngineEvent.OrderAccepted.class::isInstance).findFirst()
                    .ifPresent(e -> order.accepted(e.sequence()));

            for (Trade trade : result.trades()) {
                s.settle(trade);
            }

            // ---- finish the incoming order
            if (result.status() == OrderStatus.CANCELLED) { // market order remainder: never rests
                releaseEverything(order, owner, "unfilled market order remainder");
                order.cancelRemaining();
            } else if (order.getStatus() == OrderStatus.FILLED && order.getReservedAmount().signum() > 0) {
                accounts.releaseFunds(owner, order.getReservedAmount(), order.getId(), "order filled");
                order.takeReservation(order.getReservedAmount());
            }
            if (order.getStatus() != result.status()) {
                throw new IllegalStateException("Order " + order.getId() + " is " + order.getStatus()
                        + " in the database but " + result.status() + " in the engine");
            }
            events.fromEngine(result.events(), s::order);
            events.balances(s.lockedAccounts, balancesBefore, "ORDER", order.getId());
            finish(engine, order, cmd.actorUserId(), AuditAction.ORDER_PLACED, result);
            return new PlaceOutcome(OrderResponse.from(order), false);
        });
    }

    private PlaceOutcome replay(TradingOrder existing, String fingerprint) {
        if (!existing.getRequestFingerprint().equals(fingerprint)) {
            throw new ExchangeProException(ErrorCode.IDEMPOTENCY_KEY_REUSED,
                    "This Idempotency-Key was already used for a different order");
        }
        return new PlaceOutcome(OrderResponse.from(existing), true);
    }

    private PlaceOutcome rejectBeforeEngine(TradingOrder order, PlaceCommand cmd, RejectReason reason,
                                            Map<String, ?> facts) {
        order.reject(reason);
        events.rejected(order, reason);
        Map<String, Object> details = new LinkedHashMap<>(orderFacts(order));
        details.put("reason", reason);
        details.putAll(facts);
        audit.record(AuditAction.ORDER_REJECTED, cmd.actorUserId(), order.getAccountId(), "ORDER", order.getId(),
                details);
        return new PlaceOutcome(OrderResponse.from(order), false);
    }

    /** Releases the order's remaining cash reservation (BUY) or its open shares (SELL). */
    private void releaseEverything(TradingOrder order, Account owner, String reason) {
        if (order.getSide() == Side.BUY) {
            BigDecimal left = order.getReservedAmount();
            if (left.signum() > 0) {
                accounts.releaseFunds(owner, left, order.getId(), reason);
                order.takeReservation(left);
            }
        } else {
            positions.release(order.getAccountId(), order.getSymbol(), order.openQuantity());
        }
    }

    private void finish(MatchingEngine engine, TradingOrder order, UUID actor, AuditAction action, MatchResult r) {
        saveSequence(engine);
        Map<String, Object> details = new LinkedHashMap<>(orderFacts(order));
        details.put("trades", r.trades().size());
        if (r.rejectReason() != null) {
            details.put("reason", r.rejectReason());
        }
        audit.record(action, actor, order.getAccountId(), "ORDER", order.getId(), details);
    }

    private static Map<String, Object> orderFacts(TradingOrder o) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("symbol", o.getSymbol());
        m.put("side", o.getSide());
        m.put("type", o.getType());
        m.put("quantity", o.getQuantity());
        m.put("limitPrice", o.getLimitPrice() == null ? null : o.getLimitPrice().toPlainString());
        m.put("status", o.getStatus());
        m.put("filledQuantity", o.getFilledQuantity());
        m.put("averagePrice", o.averagePrice() == null ? null : o.averagePrice().toPlainString());
        return m;
    }

    private void saveSequence(MatchingEngine engine) {
        EngineState state = engineStates.findById(engine.symbol()).orElseGet(() -> new EngineState(engine.symbol()));
        state.update(engine.lastSequence(), Instant.now(clock));
        engineStates.save(state);
    }

    // ================================================================== cancel

    record CancelCommand(UUID orderId, UUID accountId, UUID actorUserId) {}

    OrderResponse cancel(MatchingEngine engine, CancelCommand cmd) {
        OrderResponse response = cancelInTransaction(engine, cmd);
        bookChanged(engine.symbol());
        return response;
    }

    private OrderResponse cancelInTransaction(MatchingEngine engine, CancelCommand cmd) {
        return tx.execute(status -> {
            TradingOrder order = orders.findByIdAndAccountId(cmd.orderId(), cmd.accountId())
                    .orElseThrow(() -> new ResourceNotFoundException("Order", cmd.orderId()));
            if (order.getStatus() == OrderStatus.CANCELLED) {
                return OrderResponse.from(order); // cancelling twice is harmless (idempotent)
            }
            if (!order.isOpen()) {
                throw new ExchangeProException(ErrorCode.ORDER_NOT_CANCELLABLE,
                        "Order is " + order.getStatus() + " and can no longer be cancelled")
                        .with("status", order.getStatus());
            }
            Map<UUID, Account> locked = accounts.lockForUpdate(Set.of(cmd.accountId()));
            Account owner = locked.get(cmd.accountId());
            Map<UUID, BigDecimal[]> balancesBefore = TradingEvents.snapshot(locked);
            CancelResult result = engine.cancel(new CancelRequest(order.getId(), cmd.accountId(), order.getSymbol()));
            if (!result.cancelled() || result.cancelledQuantity() != order.openQuantity()) {
                throw new IllegalStateException("Order " + order.getId() + " is open in the database but the engine "
                        + "could not cancel it (" + result.rejectReason() + ")");
            }
            releaseEverything(order, owner, "order cancelled");
            long cancelledQty = order.openQuantity();
            order.cancelRemaining();
            events.fromEngine(result.events(), id -> order);
            events.balances(locked, balancesBefore, "ORDER_CANCELLED", order.getId());
            saveSequence(engine);
            Map<String, Object> details = new LinkedHashMap<>(orderFacts(order));
            details.put("cancelledQuantity", cancelledQty);
            audit.record(AuditAction.ORDER_CANCELLED, cmd.actorUserId(), order.getAccountId(), "ORDER",
                    order.getId(), details);
            return OrderResponse.from(order);
        });
    }

    // ================================================================== settlement

    /** State of one transaction: the locked accounts and the orders touched so far. */
    private final class Settlement {
        private final String symbol;
        private final Map<UUID, Account> lockedAccounts;
        private final Map<UUID, TradingOrder> orderCache = new HashMap<>();

        Settlement(String symbol, Map<UUID, Account> lockedAccounts) {
            this.symbol = symbol;
            this.lockedAccounts = lockedAccounts;
        }

        void cache(TradingOrder order) {
            orderCache.put(order.getId(), order);
        }

        Account account(UUID id) {
            Account a = lockedAccounts.get(id);
            if (a == null) {
                // The preview guarantees every counterparty was locked up front; anything else is a bug.
                throw new IllegalStateException("Account " + id + " was not locked before settlement");
            }
            return a;
        }

        TradingOrder order(UUID id) {
            return orderCache.computeIfAbsent(id, key -> orders.findById(key)
                    .filter(TradingOrder::isOpen)
                    .orElseThrow(() -> new IllegalStateException("Resting order " + key + " is not open in the database")));
        }

        /**
         * One trade: cash from buyer to seller (via the ledger), shares from seller to buyer, both orders
         * updated, trade stored.
         */
        void settle(Trade t) {
            TradingOrder buy = order(t.buyOrderId());
            TradingOrder sell = order(t.sellOrderId());
            Account buyer = account(t.buyOwnerId());
            Account seller = account(t.sellOwnerId());
            BigDecimal qty = BigDecimal.valueOf(t.quantity());
            BigDecimal cost = Money.normalize(t.price().multiply(qty));
            BigDecimal consumed = Money.normalize(buy.reservationPerShare(t.price()).multiply(qty));

            buy.takeReservation(consumed);
            accounts.settleTrade(buyer, seller, consumed, cost, t.tradeId(),
                    "Trade " + symbol + " " + t.quantity() + " @ " + t.price().toPlainString());
            buy.recordFill(t.quantity(), t.price());
            sell.recordFill(t.quantity(), t.price());
            positions.applySell(seller.getId(), symbol, t.quantity(), t.price());
            positions.applyBuy(buyer.getId(), symbol, t.quantity(), t.price());
            trades.record(t);
        }
    }
}
