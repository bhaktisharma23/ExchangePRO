package com.exchangepro.marketdata;

import com.exchangepro.events.EventCodec;
import com.exchangepro.events.EventEnvelope;
import com.exchangepro.events.EventPayloads.PriceEvent;
import com.exchangepro.events.EventType;
import com.exchangepro.events.PoisonEventException;
import com.exchangepro.events.Topics;
import com.exchangepro.infrastructure.redis.LatestPriceCache;
import com.exchangepro.infrastructure.redis.LatestPriceCache.CachedPrice;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Keeps the Redis latest-price cache current from {@code MarketPriceUpdated} events.
 *
 * <p>Idempotent without a de-duplication table: storing a price is "keep the newest", so processing the same or
 * an older event again changes nothing (see {@link LatestPriceCache#putIfNewer}).
 */
@Component
class PriceCacheConsumer {

    static final String GROUP = "exchangepro-price-cache";

    private final EventCodec codec;
    private final LatestPriceCache cache;
    private final MeterRegistry meters;

    PriceCacheConsumer(EventCodec codec, LatestPriceCache cache, MeterRegistry meters) {
        this.codec = codec;
        this.cache = cache;
        this.meters = meters;
    }

    @KafkaListener(id = "price-cache", topics = Topics.MARKET_PRICES, groupId = GROUP)
    void onMessage(String message) {
        EventEnvelope envelope = codec.parse(message);
        if (!EventType.MARKET_PRICE_UPDATED.wireName().equals(envelope.eventType())) {
            throw new PoisonEventException("Unexpected event " + envelope.eventType() + " on " + Topics.MARKET_PRICES);
        }
        PriceEvent p = codec.payload(envelope, EventType.MARKET_PRICE_UPDATED, PriceEvent.class);
        if (p.symbol() == null || p.lastPrice() == null || p.timestamp() == null) {
            throw new PoisonEventException("Price event without symbol, price or timestamp");
        }
        boolean stored = cache.putIfNewer(new CachedPrice(p.symbol(), p.lastPrice(), p.bid(), p.ask(),
                p.changePercent(), p.source(), p.timestamp()));
        meters.counter("exchangepro.events.consumed", "consumer", GROUP, "outcome", stored ? "applied" : "stale")
                .increment();
    }
}
