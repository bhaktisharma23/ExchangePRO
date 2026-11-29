package com.exchangepro.trading;

import com.exchangepro.account.Account;
import com.exchangepro.events.EventPayloads.BalanceEvent;
import com.exchangepro.events.EventPayloads.OrderEvent;
import com.exchangepro.events.EventPayloads.TradeEvent;
import com.exchangepro.events.EventType;
import com.exchangepro.infrastructure.outbox.OutboxWriter;
import com.exchangepro.matching.EngineEvent;
import com.exchangepro.matching.RejectReason;
import com.exchangepro.matching.Trade;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.stereotype.Component;

/**
 * Turns what happened in one order transaction into outbox events (published to Kafka afterwards).
 * Always called inside that transaction, so events exist exactly when the change was committed.
 */
@Component
class TradingEvents {

    private final OutboxWriter outbox;

    TradingEvents(OutboxWriter outbox) {
        this.outbox = outbox;
    }

    void placed(TradingOrder o) {
        order(EventType.ORDER_PLACED, o, base(o, "OPEN"));
    }

    /** A rejection decided by the trading layer before the engine (insufficient funds or shares). */
    void rejected(TradingOrder o, RejectReason reason) {
        order(EventType.ORDER_REJECTED, o, with(base(o, "REJECTED"), b -> b.reason = reason.name()));
    }

    /**
     * Translates the engine's events, in engine order. {@code orders} gives the persisted order for any order
     * id involved (the incoming order and every resting order it traded with).
     */
    void fromEngine(List<EngineEvent> events, Function<UUID, TradingOrder> orders) {
        for (EngineEvent e : events) {
            switch (e) {
                case EngineEvent.OrderAccepted a -> order(EventType.ORDER_ACCEPTED, orders.apply(a.orderId()),
                        with(base(orders.apply(a.orderId()), "OPEN"), b -> b.sequence = a.sequence()));
                case EngineEvent.OrderRejected r -> order(EventType.ORDER_REJECTED, orders.apply(r.orderId()),
                        with(base(orders.apply(r.orderId()), "REJECTED"), b -> {
                            b.reason = r.reason().name();
                            b.sequence = r.sequence();
                        }));
                case EngineEvent.OrderPartiallyFilled f -> order(EventType.ORDER_PARTIALLY_FILLED,
                        orders.apply(f.orderId()), with(base(orders.apply(f.orderId()), "PARTIALLY_FILLED"), b -> {
                            b.filled = f.filledQuantity();
                            b.remaining = f.remainingQuantity();
                            b.lastQty = f.lastQuantity();
                            b.lastPrice = f.lastPrice();
                            b.avg = f.averagePrice();
                            b.sequence = f.sequence();
                        }));
                case EngineEvent.OrderFilled f -> order(EventType.ORDER_FILLED, orders.apply(f.orderId()),
                        with(base(orders.apply(f.orderId()), "FILLED"), b -> {
                            b.filled = f.filledQuantity();
                            b.remaining = 0L;
                            b.lastQty = f.lastQuantity();
                            b.lastPrice = f.lastPrice();
                            b.avg = f.averagePrice();
                            b.sequence = f.sequence();
                        }));
                case EngineEvent.OrderCancelled c -> order(EventType.ORDER_CANCELLED, orders.apply(c.orderId()),
                        with(base(orders.apply(c.orderId()), "CANCELLED"), b -> {
                            b.filled = c.filledQuantity();
                            b.cancelled = c.cancelledQuantity();
                            b.remaining = 0L;
                            b.reason = c.reason().name();
                            b.sequence = c.sequence();
                        }));
                case EngineEvent.TradeExecuted t -> trade(t.trade());
            }
        }
    }

    /** BalanceUpdated for every account whose cash changed in this transaction. */
    void balances(Map<UUID, Account> accounts, Map<UUID, BigDecimal[]> before, String cause, UUID orderId) {
        for (Account a : accounts.values()) {
            BigDecimal[] old = before.get(a.getId());
            if (old != null && old[0].compareTo(a.getAvailableBalance()) == 0
                    && old[1].compareTo(a.getReservedBalance()) == 0) {
                continue;
            }
            outbox.append(EventType.BALANCE_UPDATED, "ACCOUNT", a.getId().toString(), a.getId().toString(),
                    new BalanceEvent(a.getId(), a.getAvailableBalance(), a.getReservedBalance(), a.getTotalBalance(),
                            cause, orderId));
        }
    }

    static Map<UUID, BigDecimal[]> snapshot(Map<UUID, Account> accounts) {
        Map<UUID, BigDecimal[]> m = new HashMap<>();
        accounts.forEach((id, a) -> m.put(id, new BigDecimal[] {a.getAvailableBalance(), a.getReservedBalance()}));
        return m;
    }

    private void trade(Trade t) {
        outbox.append(EventType.TRADE_EXECUTED, "TRADE", t.tradeId().toString(), t.symbol(),
                new TradeEvent(t.tradeId(), t.symbol(), t.price(), t.quantity(), t.buyOrderId(), t.buyOwnerId(),
                        t.sellOrderId(), t.sellOwnerId(), t.takerSide().name(), t.sequence(), t.executedAt()));
    }

    private void order(EventType type, TradingOrder o, Builder b) {
        outbox.append(type, "ORDER", o.getId().toString(), o.getAccountId().toString(), b.build(o));
    }

    // ------------------------------------------------------------------ payload builder

    /** Mutable helper so each event sets only the fields that apply to it. */
    private static final class Builder {
        String status;
        Long filled;
        Long remaining;
        Long cancelled;
        Long lastQty;
        BigDecimal lastPrice;
        BigDecimal avg;
        String reason;
        Long sequence;

        OrderEvent build(TradingOrder o) {
            return new OrderEvent(o.getId(), o.getAccountId(), o.getSymbol(), o.getSide().name(), o.getType().name(),
                    o.getQuantity(), o.getLimitPrice(), status, filled, remaining, cancelled, lastQty, lastPrice, avg,
                    reason, sequence);
        }
    }

    private static Builder base(TradingOrder o, String status) {
        Builder b = new Builder();
        b.status = status;
        b.filled = 0L;
        b.remaining = o.getQuantity();
        return b;
    }

    private static Builder with(Builder b, java.util.function.Consumer<Builder> change) {
        change.accept(b);
        return b;
    }
}
