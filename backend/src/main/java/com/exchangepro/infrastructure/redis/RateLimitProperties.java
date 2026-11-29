package com.exchangepro.infrastructure.redis;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param orders per user: order placement and cancellation
 * @param auth   per client IP: login and registration (slows down password guessing and mass sign-ups)
 */
@Validated
@ConfigurationProperties(prefix = "exchangepro.rate-limit")
public record RateLimitProperties(boolean enabled, @NotNull @Valid Limit orders, @NotNull @Valid Limit auth) {

    public record Limit(@Min(1) int capacity, @DecimalMin("0.001") double refillPerSecond) {}

    RateLimiter.Policy ordersPolicy() {
        return new RateLimiter.Policy("orders", orders.capacity(), orders.refillPerSecond());
    }

    RateLimiter.Policy authPolicy() {
        return new RateLimiter.Policy("auth", auth.capacity(), auth.refillPerSecond());
    }
}
