package com.exchangepro.infrastructure.outbox;

import com.exchangepro.events.EventCodec;
import com.exchangepro.events.EventEnvelope;
import com.exchangepro.events.EventType;
import java.time.Clock;
import java.time.Instant;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records an event in the outbox table.
 *
 * <p><b>Why not send to Kafka directly?</b> A database transaction and a Kafka send cannot be made atomic
 * together. If we sent first and the transaction then rolled back, consumers would see an event for something
 * that never happened; if we committed first and the app crashed before sending, the event would be lost. Writing
 * the event as a row in the SAME transaction as the change makes the two inseparable; the {@link OutboxRelay}
 * publishes committed rows afterwards. This is the <i>transactional outbox</i> pattern.
 */
@Component
public class OutboxWriter {

    private final OutboxRepository repository;
    private final EventCodec codec;
    private final Clock clock;

    public OutboxWriter(OutboxRepository repository, EventCodec codec, Clock clock) {
        this.repository = repository;
        this.codec = codec;
        this.clock = clock;
    }

    /**
     * @param aggregateType ORDER, TRADE, ACCOUNT ...
     * @param messageKey    Kafka key: events with the same key are delivered in order
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public EventEnvelope append(EventType type, String aggregateType, String aggregateId, String messageKey,
                                Object payload) {
        Instant now = Instant.now(clock);
        EventEnvelope envelope = codec.envelope(type, aggregateType, aggregateId, payload, now);
        repository.save(new OutboxEvent(envelope.eventId(), type.wireName(), type.version(), type.topic(),
                messageKey, aggregateType, aggregateId, codec.toJson(envelope), now));
        return envelope;
    }
}
