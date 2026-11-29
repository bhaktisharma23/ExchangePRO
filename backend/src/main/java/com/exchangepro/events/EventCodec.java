package com.exchangepro.events;

import com.exchangepro.common.web.CorrelationIdFilter;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

/** Builds, serializes and parses {@link EventEnvelope}s. The single place that knows the wire format. */
@Component
public class EventCodec {

    private final ObjectMapper json;

    public EventCodec(ObjectMapper objectMapper) {
        // Consumers must tolerate fields added by newer producers (backwards-compatible evolution).
        this.json = objectMapper.copy().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    }

    public EventEnvelope envelope(EventType type, String aggregateType, String aggregateId, Object payload,
                                  Instant occurredAt) {
        return new EventEnvelope(UUID.randomUUID(), type.wireName(), type.version(), occurredAt, aggregateType,
                aggregateId, MDC.get(CorrelationIdFilter.MDC_KEY), json.valueToTree(payload));
    }

    public String toJson(EventEnvelope envelope) {
        try {
            return json.writeValueAsString(envelope);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot serialize event", ex);
        }
    }

    /** @throws PoisonEventException for anything that is not a valid envelope */
    public EventEnvelope parse(String message) {
        try {
            EventEnvelope e = json.readValue(message, EventEnvelope.class);
            if (e.eventId() == null || e.eventType() == null || e.eventVersion() <= 0 || e.payload() == null) {
                throw new PoisonEventException("Incomplete event envelope");
            }
            return e;
        } catch (JsonProcessingException | IllegalArgumentException ex) {
            throw new PoisonEventException("Message is not a valid event envelope", ex);
        }
    }

    /**
     * Checks type and version, then converts the payload.
     *
     * @throws PoisonEventException if the event's version is newer than this consumer understands
     */
    public <T> T payload(EventEnvelope envelope, EventType expected, Class<T> payloadType) {
        if (envelope.eventVersion() > expected.version()) {
            throw new PoisonEventException("Unsupported version " + envelope.eventVersion() + " of "
                    + envelope.eventType() + " (this consumer understands up to " + expected.version() + ")");
        }
        try {
            return json.treeToValue(envelope.payload(), payloadType);
        } catch (JsonProcessingException | IllegalArgumentException ex) {
            throw new PoisonEventException("Invalid payload for " + envelope.eventType(), ex);
        }
    }

    public JsonNode tree(Object value) {
        return json.valueToTree(value);
    }
}
