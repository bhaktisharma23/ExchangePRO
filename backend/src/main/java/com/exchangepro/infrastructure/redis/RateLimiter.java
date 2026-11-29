package com.exchangepro.infrastructure.redis;

import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Token-bucket rate limiter in Redis.
 *
 * <h2>Token bucket, simply</h2>
 * Each client has a bucket holding up to {@code capacity} tokens. Every request takes one token; tokens drip back
 * in at {@code refillPerSecond}. A full bucket allows a short burst; after that the client is limited to the
 * refill rate. An empty bucket means "429 Too Many Requests, retry after X".
 *
 * <p><b>Why Redis?</b> The count must be shared by every backend instance, or a client could multiply its limit
 * by the number of instances. The whole check-and-take runs as ONE Lua script, which Redis executes atomically,
 * so two simultaneous requests can never both take the last token. Time comes from the Redis server clock, so
 * instances with slightly different clocks agree.
 */
@Component
public class RateLimiter {

    static final String KEY_PREFIX = "exchangepro:ratelimit:";

    /**
     * KEYS[1]=bucket; ARGV[1]=capacity, ARGV[2]=refill per second.
     * Returns {allowed (1/0), tokens left (floor), milliseconds until the next token}.
     */
    private static final DefaultRedisScript<List> TAKE = new DefaultRedisScript<>("""
            local capacity = tonumber(ARGV[1])
            local rate = tonumber(ARGV[2])
            local t = redis.call('TIME')
            local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
            local bucket = redis.call('HMGET', KEYS[1], 'tokens', 'ts')
            local tokens = tonumber(bucket[1])
            local ts = tonumber(bucket[2])
            if tokens == nil then
              tokens = capacity
              ts = now
            end
            tokens = math.min(capacity, tokens + math.max(0, now - ts) * rate / 1000)
            local allowed = 0
            if tokens >= 1 then
              tokens = tokens - 1
              allowed = 1
            end
            redis.call('HSET', KEYS[1], 'tokens', tostring(tokens), 'ts', tostring(now))
            redis.call('PEXPIRE', KEYS[1], math.ceil(capacity / rate * 1000) + 1000)
            local wait = 0
            if tokens < 1 then
              wait = math.ceil((1 - tokens) / rate * 1000)
            end
            return {allowed, math.floor(tokens), wait}
            """, List.class);

    private final StringRedisTemplate redis;

    public RateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public record Policy(String name, int capacity, double refillPerSecond) {}

    /** @param retryAfterMillis when the next request would be allowed (0 if a token is left) */
    public record Decision(boolean allowed, long remaining, long retryAfterMillis) {}

    /** Takes one token from {@code subject}'s bucket for {@code policy}. Throws if Redis is unavailable. */
    @SuppressWarnings("unchecked")
    public Decision tryTake(Policy policy, String subject) {
        List<Long> r = redis.execute(TAKE, List.of(KEY_PREFIX + policy.name() + ":" + subject),
                String.valueOf(policy.capacity()), String.valueOf(policy.refillPerSecond()));
        if (r == null || r.size() != 3) {
            throw new IllegalStateException("Unexpected rate-limit script result " + r);
        }
        return new Decision(r.get(0) == 1L, r.get(1), r.get(2));
    }
}
