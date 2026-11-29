package com.exchangepro.infrastructure.redis;

import com.exchangepro.instrument.InstrumentResponse;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.cache.RedisCacheManagerBuilderCustomizer;
import org.springframework.cache.Cache;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.serializer.Jackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair;

/**
 * Caching of instrument master data in Redis (cache-aside via {@code @Cacheable}).
 *
 * <p><b>Strategy:</b> instruments are read on almost every screen but change only through migrations (admin
 * editing arrives in Phase 9 and will evict the cache). So they are cached for {@link #TTL}, shared by all
 * instances. Each cache has its own TYPED JSON serializer, so nothing is deserialized into an unexpected class
 * (no polymorphic type information is stored, which avoids a known class of deserialization attacks).
 *
 * <p>Prices are NOT cached this way: they change every second (see {@link LatestPriceCache}).
 *
 * <p><b>Redis down?</b> The {@link CacheErrorHandler} logs and falls back to the database instead of failing
 * the request.
 */
@Configuration
@EnableCaching
public class CacheConfig implements CachingConfigurer {

    public static final String INSTRUMENT = "instrument";
    public static final String ACTIVE_INSTRUMENTS = "instruments-active";
    public static final String SECTORS = "instrument-sectors";
    static final Duration TTL = Duration.ofHours(1);

    private static final Logger log = LoggerFactory.getLogger(CacheConfig.class);

    @Bean
    RedisCacheManagerBuilderCustomizer exchangeProCaches(ObjectMapper objectMapper) {
        ObjectMapper mapper = objectMapper.copy();
        JavaType instrument = mapper.constructType(InstrumentResponse.class);
        JavaType instruments = mapper.getTypeFactory().constructCollectionType(List.class, InstrumentResponse.class);
        JavaType strings = mapper.getTypeFactory().constructCollectionType(List.class, String.class);
        return builder -> builder
                // Evictions inside a transaction happen only after it COMMITS, so a reader cannot re-cache the
                // old value in between (e.g. when an admin halts trading).
                .transactionAware()
                .withCacheConfiguration(INSTRUMENT, typed(mapper, instrument))
                .withCacheConfiguration(ACTIVE_INSTRUMENTS, typed(mapper, instruments))
                .withCacheConfiguration(SECTORS, typed(mapper, strings));
    }

    private static RedisCacheConfiguration typed(ObjectMapper mapper, JavaType type) {
        return RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(TTL)
                .prefixCacheNameWith("exchangepro:cache:v2:") // v2: InstrumentResponse gained tradingEnabled
                .disableCachingNullValues()
                .serializeValuesWith(SerializationPair.fromSerializer(new Jackson2JsonRedisSerializer<>(mapper, type)));
    }

    @Override
    public CacheErrorHandler errorHandler() {
        return new CacheErrorHandler() {
            @Override
            public void handleCacheGetError(RuntimeException ex, Cache cache, Object key) {
                log.warn("Cache {} unavailable on read, using the database: {}", cache.getName(), ex.getMessage());
            }

            @Override
            public void handleCachePutError(RuntimeException ex, Cache cache, Object key, Object value) {
                log.warn("Cache {} unavailable on write: {}", cache.getName(), ex.getMessage());
            }

            @Override
            public void handleCacheEvictError(RuntimeException ex, Cache cache, Object key) {
                log.warn("Cache {} unavailable on evict: {}", cache.getName(), ex.getMessage());
            }

            @Override
            public void handleCacheClearError(RuntimeException ex, Cache cache) {
                log.warn("Cache {} unavailable on clear: {}", cache.getName(), ex.getMessage());
            }
        };
    }
}
