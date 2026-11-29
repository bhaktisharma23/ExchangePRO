package com.exchangepro.infrastructure.redis;

import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * "This user was disabled" markers shared by all backend instances.
 *
 * <p>Access tokens are stateless and stay valid until they expire (15 minutes). When an administrator disables
 * a user, the user's id is put here for slightly longer than an access token can live; {@code DisabledUserFilter}
 * then refuses that user's requests immediately instead of up to 15 minutes later. After the marker expires every
 * remaining token has expired too, and the disabled account cannot obtain a new one.
 */
@Component
public class DisabledUsers {

    private static final Logger log = LoggerFactory.getLogger(DisabledUsers.class);
    static final String KEY_PREFIX = "exchangepro:disabled-user:";

    private final StringRedisTemplate redis;
    private final Duration ttl;

    public DisabledUsers(StringRedisTemplate redis,
                         com.exchangepro.auth.SecurityProperties security) {
        this.redis = redis;
        this.ttl = security.jwt().accessTokenTtl().plusMinutes(5); // + clock-skew allowance
    }

    public void markDisabled(UUID userId) {
        redis.opsForValue().set(KEY_PREFIX + userId, "1", ttl);
    }

    public void clear(UUID userId) {
        redis.delete(KEY_PREFIX + userId);
    }

    /** Fails open: if Redis is unreachable, the token's normal 15-minute expiry still applies. */
    public boolean isDisabled(String userId) {
        try {
            return Boolean.TRUE.equals(redis.hasKey(KEY_PREFIX + userId));
        } catch (RuntimeException ex) {
            log.warn("Disabled-user check unavailable: {}", ex.getMessage());
            return false;
        }
    }
}
