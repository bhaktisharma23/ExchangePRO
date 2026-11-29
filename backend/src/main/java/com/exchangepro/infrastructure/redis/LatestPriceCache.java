package com.exchangepro.infrastructure.redis;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Latest SIMULATED price per instrument in Redis, filled by the market-price consumer.
 *
 * <p><b>Why Redis?</b> Inside one backend instance the simulator's in-memory state is faster. Redis is for
 * readers that do not run the simulator: other backend instances behind a load balancer, and services that may be
 * split out later (portfolio, leaderboard). They all read one shared, always-current copy.
 *
 * <p><b>Idempotent and order-safe:</b> a price only replaces the stored one if its timestamp is NEWER (checked
 * atomically in a Lua script). Duplicate or late messages therefore never move the price backwards.
 */
@Component
public class LatestPriceCache {

    static final String KEY_PREFIX = "exchangepro:price:";
    private static final Duration TTL = Duration.ofDays(1);

    /** KEYS[1]=hash; ARGV = ts, last, bid, ask, changePercent, source, ttlSeconds. Returns 1 if stored. */
    private static final DefaultRedisScript<Long> PUT_IF_NEWER = new DefaultRedisScript<>("""
            local current = redis.call('HGET', KEYS[1], 'ts')
            if current and tonumber(current) >= tonumber(ARGV[1]) then
              return 0
            end
            redis.call('HSET', KEYS[1], 'ts', ARGV[1], 'last', ARGV[2], 'bid', ARGV[3], 'ask', ARGV[4],
                       'changePercent', ARGV[5], 'source', ARGV[6])
            redis.call('EXPIRE', KEYS[1], tonumber(ARGV[7]))
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;

    public LatestPriceCache(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public record CachedPrice(String symbol, BigDecimal lastPrice, BigDecimal bid, BigDecimal ask,
                              BigDecimal changePercent, String source, Instant timestamp) {}

    /** @return true if stored, false if a newer (or the same) price was already there */
    public boolean putIfNewer(CachedPrice p) {
        Long stored = redis.execute(PUT_IF_NEWER, List.of(KEY_PREFIX + p.symbol()),
                String.valueOf(p.timestamp().toEpochMilli()), p.lastPrice().toPlainString(), str(p.bid()),
                str(p.ask()), str(p.changePercent()), p.source(), String.valueOf(TTL.toSeconds()));
        return stored != null && stored == 1L;
    }

    public Optional<CachedPrice> get(String symbol) {
        Map<Object, Object> h = redis.opsForHash().entries(KEY_PREFIX + symbol);
        if (h.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new CachedPrice(symbol, dec(h.get("last")), dec(h.get("bid")), dec(h.get("ask")),
                dec(h.get("changePercent")), (String) h.get("source"),
                Instant.ofEpochMilli(Long.parseLong((String) h.get("ts")))));
    }

    private static String str(BigDecimal v) {
        return v == null ? "" : v.toPlainString();
    }

    private static BigDecimal dec(Object v) {
        return v == null || ((String) v).isEmpty() ? null : new BigDecimal((String) v);
    }
}
