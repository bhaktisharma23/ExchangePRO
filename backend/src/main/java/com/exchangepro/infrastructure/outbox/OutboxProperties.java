package com.exchangepro.infrastructure.outbox;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param enabled        run the relay (events are always WRITTEN to the outbox; this only controls publishing)
 * @param pollInterval   pause between relay runs when there is nothing to publish
 * @param batchSize      events claimed per transaction
 * @param sendTimeout    how long to wait for Kafka to acknowledge one event
 * @param maxBackoff     longest wait before retrying a failed event
 * @param retention      published events are deleted after this long
 * @param healthMaxDelay outbox health is DOWN when an unpublished event is older than this
 */
@Validated
@ConfigurationProperties(prefix = "exchangepro.outbox")
public record OutboxProperties(boolean enabled,
                               @NotNull Duration pollInterval,
                               @Min(1) @Max(1000) int batchSize,
                               @NotNull Duration sendTimeout,
                               @NotNull Duration maxBackoff,
                               @NotNull Duration retention,
                               @NotNull Duration healthMaxDelay) {}
