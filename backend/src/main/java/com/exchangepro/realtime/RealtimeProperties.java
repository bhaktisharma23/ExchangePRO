package com.exchangepro.realtime;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param maxSessionsPerUser  further connections of the same user are refused (protects the server)
 * @param heartbeat           STOMP heartbeat in both directions: dead connections are noticed within ~2x this
 * @param expiryCheckInterval how often connections whose access token has expired are closed
 * @param bookPushInterval    order-book updates per instrument are coalesced to at most one per interval
 */
@Validated
@ConfigurationProperties(prefix = "exchangepro.realtime")
public record RealtimeProperties(@Min(1) @Max(50) int maxSessionsPerUser,
                                 @NotNull Duration heartbeat,
                                 @NotNull Duration expiryCheckInterval,
                                 @NotNull Duration bookPushInterval) {}
