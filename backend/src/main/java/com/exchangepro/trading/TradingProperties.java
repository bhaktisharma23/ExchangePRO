package com.exchangepro.trading;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** @param responseTimeout how long an HTTP request waits for the engine thread before answering 503 */
@Validated
@ConfigurationProperties(prefix = "exchangepro.trading")
public record TradingProperties(@NotNull Duration responseTimeout) {}
