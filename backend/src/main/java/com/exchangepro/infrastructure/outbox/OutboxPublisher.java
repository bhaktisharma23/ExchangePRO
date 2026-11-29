package com.exchangepro.infrastructure.outbox;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * One relay step: publish the next batch of committed events, in order.
 *
 * <h2>Delivery guarantee: at least once</h2>
 * An event is marked published only after Kafka acknowledged it ({@code acks=all}). If the app crashes between
 * the acknowledgement and the commit of "published", the event is sent again after restart. Duplicates are
 * therefore possible, losses are not; every consumer ignores events it has already processed (by event id).
 * We do NOT claim end-to-end exactly-once delivery.
 *
 * <h2>Ordering</h2>
 * Events are sent one by one in {@code sequence_number} order and the batch stops at the first failure, so a
 * later event is never published before an earlier one that failed.
 */
@Component
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

    private final OutboxRepository repository;
    private final KafkaTemplate<String, String> kafka;
    private final OutboxProperties properties;
    private final Clock clock;
    private final Counter published;
    private final Counter failures;

    public OutboxPublisher(OutboxRepository repository, KafkaTemplate<String, String> kafka,
                           OutboxProperties properties, Clock clock, MeterRegistry meters) {
        this.repository = repository;
        this.kafka = kafka;
        this.properties = properties;
        this.clock = clock;
        this.published = Counter.builder("exchangepro.outbox.published")
                .description("Events published from the outbox to Kafka").register(meters);
        this.failures = Counter.builder("exchangepro.outbox.publish.failures")
                .description("Failed attempts to publish an outbox event").register(meters);
    }

    /** @return how many events were published (0 = nothing due) */
    @Transactional
    public int publishBatch() {
        List<OutboxEvent> batch = repository.claimDue(Instant.now(clock), properties.batchSize());
        int sent = 0;
        for (OutboxEvent event : batch) {
            try {
                ProducerRecord<String, String> record = new ProducerRecord<>(event.getTopic(), event.getMessageKey(),
                        event.getPayload());
                record.headers().add("eventId", event.getId().toString().getBytes(StandardCharsets.UTF_8));
                record.headers().add("eventType", event.getEventType().getBytes(StandardCharsets.UTF_8));
                record.headers().add("eventVersion",
                        String.valueOf(event.getEventVersion()).getBytes(StandardCharsets.UTF_8));
                kafka.send(record).get(properties.sendTimeout().toMillis(), TimeUnit.MILLISECONDS);
                event.markPublished(Instant.now(clock));
                published.increment();
                sent++;
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                event.markFailed(Instant.now(clock), "interrupted", properties.maxBackoff());
                break;
            } catch (Exception ex) {
                failures.increment();
                Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                event.markFailed(Instant.now(clock), cause.getClass().getSimpleName() + ": " + cause.getMessage(),
                        properties.maxBackoff());
                log.warn("Could not publish outbox event {} ({}) to {} (attempt {}): {}; will retry",
                        event.getId(), event.getEventType(), event.getTopic(), event.getAttempts(),
                        cause.getMessage());
                break; // keep the order: later events wait for this one
            }
        }
        return sent;
    }

    /** Deletes published events older than the retention period. */
    @Transactional
    public int purgePublished() {
        return repository.deletePublishedBefore(Instant.now(clock).minus(properties.retention()));
    }

    @Transactional(readOnly = true)
    public long pendingCount() {
        return repository.countPending();
    }

    @Transactional(readOnly = true)
    public Instant oldestPending() {
        return repository.oldestPendingCreatedAt();
    }
}
