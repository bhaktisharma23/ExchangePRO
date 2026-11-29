package com.exchangepro.marketdata;

import com.exchangepro.events.EventCodec;
import com.exchangepro.events.EventEnvelope;
import com.exchangepro.events.EventPayloads.PriceEvent;
import com.exchangepro.events.EventType;
import com.exchangepro.events.Topics;
import com.exchangepro.marketdata.MarketResponses.QuotesMessage;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * Publishes every SIMULATED quote as a {@code MarketPriceUpdated} event.
 *
 * <p><b>Why not through the outbox?</b> The outbox exists to tie an event to a database transaction. Prices are
 * not part of one, and only the LATEST price matters: if one update is lost, the next (a second later) replaces
 * it anyway. So prices go straight to Kafka (on a compacted topic keyed by symbol).
 *
 * <p><b>Never slows the simulator:</b> sending happens on a separate thread with a small queue. If Kafka is slow or
 * down, the OLDEST pending batch is dropped, never the newest.
 */
@Component
class MarketPricePublisher implements MarketDataListener, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(MarketPricePublisher.class);
    private static final Duration WARN_EVERY = Duration.ofMinutes(1);

    private final KafkaTemplate<String, String> kafka;
    private final EventCodec codec;
    private final Counter dropped;
    private final ThreadPoolExecutor sender = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(5), r -> {
                Thread t = new Thread(r, "price-publisher");
                t.setDaemon(true);
                return t;
            }, new ThreadPoolExecutor.DiscardOldestPolicy());
    private volatile Instant lastWarning = Instant.EPOCH;

    MarketPricePublisher(KafkaTemplate<String, String> kafka, EventCodec codec, MeterRegistry meters) {
        this.kafka = kafka;
        this.codec = codec;
        this.dropped = Counter.builder("exchangepro.market.prices.publish.failures")
                .description("Price updates that could not be published to Kafka").register(meters);
    }

    @Override
    public void onQuotes(QuotesMessage message) {
        sender.execute(() -> publish(message));
    }

    private void publish(QuotesMessage message) {
        for (QuoteResponse q : message.quotes()) {
            PriceEvent payload = new PriceEvent(q.symbol(), q.lastPrice(), q.bid(), q.ask(), q.changePercent(),
                    q.volume(), message.source().label(), q.timestamp());
            EventEnvelope envelope = codec.envelope(EventType.MARKET_PRICE_UPDATED, "INSTRUMENT", q.symbol(), payload,
                    q.timestamp());
            ProducerRecord<String, String> record = new ProducerRecord<>(Topics.MARKET_PRICES, q.symbol(),
                    codec.toJson(envelope));
            record.headers().add("eventType", EventType.MARKET_PRICE_UPDATED.wireName().getBytes(StandardCharsets.UTF_8));
            record.headers().add("eventVersion", "1".getBytes(StandardCharsets.UTF_8));
            try {
                kafka.send(record).whenComplete((ok, ex) -> {
                    if (ex != null) {
                        failed(ex);
                    }
                });
            } catch (RuntimeException ex) {
                failed(ex);
                return; // Kafka unavailable: skip the rest of this batch, the next one follows in a second
            }
        }
    }

    private void failed(Throwable ex) {
        dropped.increment();
        Instant now = Instant.now();
        if (Duration.between(lastWarning, now).compareTo(WARN_EVERY) > 0) {
            lastWarning = now;
            log.warn("Could not publish simulated prices to Kafka (logged at most once a minute): {}",
                    ex.getMessage());
        }
    }

    @Override
    public void destroy() {
        sender.shutdownNow();
    }
}
