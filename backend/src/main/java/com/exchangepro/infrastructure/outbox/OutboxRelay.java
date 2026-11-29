package com.exchangepro.infrastructure.outbox;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Background thread ("outbox-relay") that keeps publishing the outbox: as fast as possible while there is a
 * backlog, every {@code pollInterval} otherwise. Also exposes the backlog as metrics and as the {@code outbox}
 * health indicator, so a stuck relay (for example Kafka down) is visible.
 */
@Component("outbox")
public class OutboxRelay implements SmartLifecycle, HealthIndicator {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final Duration PURGE_EVERY = Duration.ofHours(1);

    private final OutboxPublisher publisher;
    private final OutboxProperties properties;
    private final Clock clock;
    private final AtomicLong pending = new AtomicLong();
    private final AtomicLong oldestAgeSeconds = new AtomicLong();
    private volatile ScheduledExecutorService executor;
    private volatile Instant lastPurge = Instant.EPOCH;

    public OutboxRelay(OutboxPublisher publisher, OutboxProperties properties, Clock clock, MeterRegistry meters) {
        this.publisher = publisher;
        this.properties = properties;
        this.clock = clock;
        Gauge.builder("exchangepro.outbox.pending", pending, AtomicLong::get)
                .description("Events written but not yet published").register(meters);
        Gauge.builder("exchangepro.outbox.oldest.age.seconds", oldestAgeSeconds, AtomicLong::get)
                .description("Age of the oldest unpublished event").register(meters);
    }

    @Override
    public synchronized void start() {
        if (!properties.enabled() || executor != null) {
            return;
        }
        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "outbox-relay");
            t.setDaemon(true);
            return t;
        });
        executor.schedule(this::loop, 0, TimeUnit.MILLISECONDS);
        log.info("Outbox relay started (poll every {})", properties.pollInterval());
    }

    private void loop() {
        long delay = properties.pollInterval().toMillis();
        try {
            int sent = publisher.publishBatch();
            if (sent == properties.batchSize()) {
                delay = 0; // backlog: continue immediately
            }
            refreshBacklog();
            if (Duration.between(lastPurge, Instant.now(clock)).compareTo(PURGE_EVERY) > 0) {
                int purged = publisher.purgePublished();
                lastPurge = Instant.now(clock);
                if (purged > 0) {
                    log.info("Purged {} published outbox event(s)", purged);
                }
            }
        } catch (RuntimeException ex) {
            log.warn("Outbox relay run failed: {}", ex.getMessage());
            delay = Math.max(delay, 1000);
        } finally {
            ScheduledExecutorService ex = executor;
            if (ex != null && !ex.isShutdown()) {
                ex.schedule(this::loop, delay, TimeUnit.MILLISECONDS);
            }
        }
    }

    /** Runs one relay step synchronously (used by tests and when the background thread is disabled). */
    public int publishNow() {
        int total = 0;
        int sent;
        do {
            sent = publisher.publishBatch();
            total += sent;
        } while (sent == properties.batchSize());
        refreshBacklog();
        return total;
    }

    private void refreshBacklog() {
        pending.set(publisher.pendingCount());
        Instant oldest = publisher.oldestPending();
        oldestAgeSeconds.set(oldest == null ? 0 : Math.max(0, Duration.between(oldest, Instant.now(clock)).toSeconds()));
    }

    @Override
    public Health health() {
        try {
            refreshBacklog();
        } catch (RuntimeException ex) {
            return Health.unknown().withDetail("error", ex.getMessage()).build();
        }
        Health.Builder builder = oldestAgeSeconds.get() > properties.healthMaxDelay().toSeconds()
                ? Health.down() : Health.up();
        return builder.withDetail("relayRunning", isRunning())
                .withDetail("pendingEvents", pending.get())
                .withDetail("oldestPendingAgeSeconds", oldestAgeSeconds.get())
                .build();
    }

    @Override
    public synchronized void stop() {
        ScheduledExecutorService ex = executor;
        executor = null;
        if (ex != null) {
            ex.shutdown();
            try {
                if (!ex.awaitTermination(10, TimeUnit.SECONDS)) {
                    ex.shutdownNow();
                }
            } catch (InterruptedException e) {
                ex.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public boolean isRunning() {
        return executor != null;
    }

    /** Start after the web server and Kafka producer are ready; stop before them. */
    @Override
    public int getPhase() {
        return Integer.MAX_VALUE - 100;
    }
}
