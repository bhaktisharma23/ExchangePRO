package com.exchangepro.notification;

import com.exchangepro.account.AccountKind;
import com.exchangepro.account.AccountService;
import com.exchangepro.events.EventCodec;
import com.exchangepro.events.EventEnvelope;
import com.exchangepro.events.EventPayloads.OrderEvent;
import com.exchangepro.events.EventType;
import com.exchangepro.events.Topics;
import com.exchangepro.infrastructure.kafka.ProcessedEvents;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Creates user notifications from order events.
 *
 * <p><b>Idempotent:</b> "already processed?" check and the notification insert happen in ONE database
 * transaction ({@link ProcessedEvents}), so a duplicate delivery never creates a second notification, and a
 * failure halfway leaves nothing behind for the retry to trip over. The offset is committed only after that
 * transaction, so a crash in between means a redelivery, which is then recognised as a duplicate.
 */
@Component
class NotificationConsumer {

    static final String GROUP = "exchangepro-notifications";

    private static final Map<EventType, Notification.Type> NOTIFY = Map.of(
            EventType.ORDER_FILLED, Notification.Type.ORDER_FILLED,
            EventType.ORDER_PARTIALLY_FILLED, Notification.Type.ORDER_PARTIALLY_FILLED,
            EventType.ORDER_CANCELLED, Notification.Type.ORDER_CANCELLED,
            EventType.ORDER_REJECTED, Notification.Type.ORDER_REJECTED);

    private final EventCodec codec;
    private final ProcessedEvents processed;
    private final NotificationService notifications;
    private final AccountService accounts;
    private final TransactionTemplate tx;
    private final MeterRegistry meters;

    NotificationConsumer(EventCodec codec, ProcessedEvents processed, NotificationService notifications,
                         AccountService accounts, PlatformTransactionManager transactionManager,
                         MeterRegistry meters) {
        this.codec = codec;
        this.processed = processed;
        this.notifications = notifications;
        this.accounts = accounts;
        this.tx = new TransactionTemplate(transactionManager);
        this.meters = meters;
    }

    @KafkaListener(id = "notifications", topics = Topics.ORDERS, groupId = GROUP)
    void onMessage(String message) {
        EventEnvelope envelope = codec.parse(message);
        EventType type = EventType.fromWireName(envelope.eventType());
        Notification.Type kind = NOTIFY.get(type);
        if (kind == null) {
            return; // OrderPlaced / OrderAccepted: nothing to tell the user
        }
        OrderEvent payload = codec.payload(envelope, type, OrderEvent.class);
        boolean person = accounts.findById(payload.accountId())
                .map(a -> a.getKind() == AccountKind.USER).orElse(false);
        if (!person) {
            // The simulated market maker gets no notifications (and needs no de-duplication record).
            meters.counter("exchangepro.events.consumed", "consumer", GROUP, "outcome", "skipped").increment();
            return;
        }
        String outcome = tx.execute(status -> {
            if (!processed.firstTime(GROUP, envelope.eventId())) {
                return "duplicate";
            }
            notifications.create(envelope.eventId(), kind, payload);
            return "notified";
        });
        meters.counter("exchangepro.events.consumed", "consumer", GROUP, "outcome", outcome).increment();
    }
}
