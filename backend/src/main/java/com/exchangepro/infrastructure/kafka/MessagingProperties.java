package com.exchangepro.infrastructure.kafka;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Application-level Kafka settings (connection settings are the standard {@code spring.kafka.*}).
 *
 * @param partitions           partitions per topic (parallelism of consumers)
 * @param replicationFactor    1 for the local single-broker setup; 3 in a real cluster
 * @param retryAttempts        retries of a failing message before it goes to the dead-letter topic
 * @param retryInitialInterval first retry delay; doubles on every retry
 */
@Validated
@ConfigurationProperties(prefix = "exchangepro.kafka")
public record MessagingProperties(@Min(1) @Max(64) int partitions,
                              @Min(1) @Max(5) short replicationFactor,
                              @Min(0) @Max(10) int retryAttempts,
                              @NotNull Duration retryInitialInterval) {}
