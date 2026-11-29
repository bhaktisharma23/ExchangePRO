package com.exchangepro.matching;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Matching-engine settings ({@code exchangepro.matching.*}).
 *
 * @param partitions       number of single-threaded workers. Each instrument is always handled by the same
 *                         worker; different workers run in parallel.
 * @param queueCapacity    pending commands per worker before new ones are refused (back-pressure instead of
 *                         unbounded memory growth)
 * @param maxOrderQuantity fat-finger guard: largest order size in shares
 * @param maxPrice         fat-finger guard: highest limit price
 */
@Validated
@ConfigurationProperties(prefix = "exchangepro.matching")
public record MatchingProperties(@Min(1) @Max(64) int partitions,
                                 @Min(1) int queueCapacity,
                                 @Min(1) long maxOrderQuantity,
                                 @NotNull @DecimalMin("1") BigDecimal maxPrice) {}
