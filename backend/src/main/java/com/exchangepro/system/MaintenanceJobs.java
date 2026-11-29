package com.exchangepro.system;

import com.exchangepro.auth.RefreshTokenService;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Housekeeping that keeps tables from growing forever:
 * <ul>
 *   <li>refresh tokens expired or revoked more than {@code tokenRetention} ago (they can never be used again);</li>
 *   <li>consumer de-duplication records older than {@code processedEventRetention} (far beyond Kafka's 7-day
 *       retention, so a redelivered event can no longer exist).</li>
 * </ul>
 * Runs hourly on its own thread. Order, trade, ledger and audit history is never deleted.
 */
@Component
public class MaintenanceJobs implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(MaintenanceJobs.class);

    private final RefreshTokenService refreshTokens;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final Duration tokenRetention;
    private final Duration processedEventRetention;
    private volatile ScheduledExecutorService scheduler;

    public MaintenanceJobs(RefreshTokenService refreshTokens, JdbcTemplate jdbc, Clock clock,
                           @Value("${exchangepro.maintenance.token-retention:P7D}") Duration tokenRetention,
                           @Value("${exchangepro.maintenance.processed-event-retention:P30D}") Duration processedEventRetention) {
        this.refreshTokens = refreshTokens;
        this.jdbc = jdbc;
        this.clock = clock;
        this.tokenRetention = tokenRetention;
        this.processedEventRetention = processedEventRetention;
    }

    public record Result(int refreshTokensDeleted, int processedEventsDeleted) {}

    public Result runOnce() {
        int tokens = refreshTokens.purge(tokenRetention);
        int processed = jdbc.update("delete from processed_events where processed_at < ?",
                Timestamp.from(Instant.now(clock).minus(processedEventRetention)));
        if (tokens + processed > 0) {
            log.info("Maintenance: deleted {} old refresh token(s) and {} old processed-event record(s)", tokens, processed);
        }
        return new Result(tokens, processed);
    }

    @Override
    public synchronized void start() {
        if (scheduler != null) {
            return;
        }
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "maintenance");
            t.setDaemon(true);
            return t;
        });
        scheduler.scheduleWithFixedDelay(() -> {
            try {
                runOnce();
            } catch (RuntimeException ex) {
                log.warn("Maintenance run failed: {}", ex.getMessage());
            }
        }, 5, 60, TimeUnit.MINUTES);
    }

    @Override
    public synchronized void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
    }

    @Override
    public boolean isRunning() {
        return scheduler != null;
    }
}
