package com.exchangepro.realtime;

import com.exchangepro.events.EventCodec;
import com.exchangepro.events.EventEnvelope;
import com.exchangepro.events.EventPayloads.BalanceEvent;
import com.exchangepro.events.EventPayloads.OrderEvent;
import com.exchangepro.events.EventPayloads.TradeEvent;
import com.exchangepro.events.EventType;
import com.exchangepro.events.Topics;
import com.exchangepro.realtime.RealtimeMessages.BalanceUpdate;
import com.exchangepro.realtime.RealtimeMessages.Fill;
import com.exchangepro.realtime.RealtimeMessages.MarketTrade;
import com.exchangepro.realtime.RealtimeMessages.OrderUpdate;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.stereotype.Component;

/**
 * Turns committed trading events (Kafka, from the transactional outbox) into WebSocket pushes.
 *
 * <ul>
 *   <li>Order events to {@code /user/queue/orders} of the order's account only.</li>
 *   <li>Balance events to {@code /user/queue/balance} of that account only.</li>
 *   <li>Each trade to the public tape {@code /topic/market/trades/{symbol}} WITHOUT order or account ids, and as
 *       a private fill to the buyer's and the seller's {@code /user/queue/trades}.</li>
 * </ul>
 *
 * <p><b>Why Kafka and not directly from the order transaction?</b> Pushes then only ever describe COMMITTED
 * changes, and they work in a multi-instance deployment: every backend instance runs this relay in its OWN
 * consumer group (random id per start), so each instance receives every event and pushes it to the users
 * connected to it. A new group starts at the latest offset: past events are not replayed to browsers.
 *
 * <p><b>Best effort by design:</b> a push is a notification, not the record. Failures are logged and skipped
 * (no retries, no dead letters); the client re-reads authoritative state over REST when it (re)connects.
 */
@Component
class RealtimeEventRelay {

    private static final Logger log = LoggerFactory.getLogger(RealtimeEventRelay.class);

    private final EventCodec codec;
    private final SimpMessagingTemplate messaging;
    private final SimpUserRegistry users;
    private final MeterRegistry meters;

    RealtimeEventRelay(EventCodec codec, SimpMessagingTemplate messaging, SimpUserRegistry users, MeterRegistry meters) {
        this.codec = codec;
        this.messaging = messaging;
        this.users = users;
        this.meters = meters;
    }

    @KafkaListener(id = "realtime", topics = {Topics.ORDERS, Topics.BALANCES, Topics.TRADES},
            groupId = "exchangepro-realtime-#{T(java.util.UUID).randomUUID().toString()}",
            properties = {"auto.offset.reset=latest"})
    void onMessage(String message) {
        try {
            relay(codec.parse(message));
        } catch (RuntimeException ex) {
            meters.counter("exchangepro.websocket.push.failures").increment();
            log.debug("Real-time push skipped: {}", ex.getMessage());
        }
    }

    void relay(EventEnvelope envelope) {
        EventType type = EventType.fromWireName(envelope.eventType());
        switch (type) {
            case ORDER_PLACED, ORDER_ACCEPTED, ORDER_REJECTED, ORDER_PARTIALLY_FILLED, ORDER_FILLED, ORDER_CANCELLED -> {
                OrderEvent order = codec.payload(envelope, type, OrderEvent.class);
                toUser(order.accountId(), RealtimeDestinations.USER_ORDERS,
                        OrderUpdate.of(envelope.eventType(), envelope.occurredAt(), order));
            }
            case BALANCE_UPDATED -> {
                BalanceEvent b = codec.payload(envelope, type, BalanceEvent.class);
                toUser(b.accountId(), RealtimeDestinations.USER_BALANCE, new BalanceUpdate("BALANCE",
                        RealtimeMessages.VERSION, envelope.occurredAt(), b.availableBalance(), b.reservedBalance(),
                        b.totalBalance()));
            }
            case TRADE_EXECUTED -> {
                TradeEvent t = codec.payload(envelope, type, TradeEvent.class);
                messaging.convertAndSend(RealtimeDestinations.marketTrades(t.symbol()), new MarketTrade("TRADE",
                        RealtimeMessages.VERSION, t.tradeId(), t.symbol(), t.price(), t.quantity(), t.takerSide(),
                        t.executedAt()));
                boolean buyerTook = "BUY".equals(t.takerSide());
                toUser(t.buyAccountId(), RealtimeDestinations.USER_TRADES, fill(t, t.buyOrderId(), "BUY", buyerTook));
                toUser(t.sellAccountId(), RealtimeDestinations.USER_TRADES, fill(t, t.sellOrderId(), "SELL", !buyerTook));
            }
            default -> { }
        }
    }

    private static Fill fill(TradeEvent t, UUID orderId, String side, boolean taker) {
        return new Fill("FILL", RealtimeMessages.VERSION, t.tradeId(), orderId, t.symbol(), side, t.price(),
                t.quantity(), taker ? "TAKER" : "MAKER", t.executedAt());
    }

    /** Sends only if that account has an open connection to THIS instance (cheap check, no work otherwise). */
    private void toUser(UUID accountId, String queue, Object payload) {
        if (accountId == null || users.getUser(accountId.toString()) == null) {
            return;
        }
        messaging.convertAndSendToUser(accountId.toString(), queue, payload);
        meters.counter("exchangepro.websocket.pushes", "queue", queue).increment();
    }
}
