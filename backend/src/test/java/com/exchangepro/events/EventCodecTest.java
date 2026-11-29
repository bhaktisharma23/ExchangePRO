package com.exchangepro.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.exchangepro.events.EventPayloads.PriceEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Wire format and versioning rules of the event envelope. */
class EventCodecTest {

    private final EventCodec codec = new EventCodec(new ObjectMapper().findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS));

    private static PriceEvent price() {
        return new PriceEvent("TCS", new BigDecimal("3500.05"), new BigDecimal("3500.00"), new BigDecimal("3500.10"),
                new BigDecimal("0.12"), 1000, "SIMULATED DATA", Instant.parse("2026-11-29T10:00:00Z"));
    }

    @Test
    void roundTripKeepsEverythingAndMoneyIsAString() {
        EventEnvelope out = codec.envelope(EventType.MARKET_PRICE_UPDATED, "INSTRUMENT", "TCS", price(),
                Instant.parse("2026-11-29T10:00:00Z"));
        String json = codec.toJson(out);
        assertThat(json).contains("\"eventType\":\"MarketPriceUpdated\"", "\"eventVersion\":1",
                "\"lastPrice\":\"3500.05\"");

        EventEnvelope in = codec.parse(json);
        assertThat(in.eventId()).isEqualTo(out.eventId());
        PriceEvent p = codec.payload(in, EventType.MARKET_PRICE_UPDATED, PriceEvent.class);
        assertThat(p.lastPrice()).isEqualByComparingTo("3500.05");
        assertThat(p.timestamp()).isEqualTo(Instant.parse("2026-11-29T10:00:00Z"));
    }

    @Test
    void unknownFieldsFromANewerCompatibleProducerAreIgnored() {
        String json = codec.toJson(codec.envelope(EventType.MARKET_PRICE_UPDATED, "INSTRUMENT", "TCS", price(),
                Instant.now())).replace("\"symbol\":\"TCS\"", "\"symbol\":\"TCS\",\"addedLater\":42");
        PriceEvent p = codec.payload(codec.parse(json.replace("\"eventId\"", "\"newEnvelopeField\":true,\"eventId\"")),
                EventType.MARKET_PRICE_UPDATED, PriceEvent.class);
        assertThat(p.symbol()).isEqualTo("TCS");
    }

    @Test
    void aNewerVersionThanTheConsumerUnderstandsIsPoison() {
        String json = codec.toJson(codec.envelope(EventType.MARKET_PRICE_UPDATED, "INSTRUMENT", "TCS", price(),
                Instant.now())).replace("\"eventVersion\":1", "\"eventVersion\":2");
        EventEnvelope envelope = codec.parse(json);
        assertThatThrownBy(() -> codec.payload(envelope, EventType.MARKET_PRICE_UPDATED, PriceEvent.class))
                .isInstanceOf(PoisonEventException.class).hasMessageContaining("Unsupported version 2");
    }

    @Test
    void invalidMessagesArePoison() {
        assertThatThrownBy(() -> codec.parse("not json")).isInstanceOf(PoisonEventException.class);
        assertThatThrownBy(() -> codec.parse("{\"eventType\":\"OrderPlaced\"}")).isInstanceOf(PoisonEventException.class);
        assertThatThrownBy(() -> EventType.fromWireName("SomethingElse")).isInstanceOf(PoisonEventException.class);
    }
}
