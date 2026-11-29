package com.exchangepro.events;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.UUID;

/**
 * The JSON shape of every message on every topic.
 *
 * <pre>{@code
 * { "eventId": "…", "eventType": "OrderFilled", "eventVersion": 1, "occurredAt": "…",
 *   "aggregateType": "ORDER", "aggregateId": "…", "correlationId": "…", "payload": { … } }
 * }</pre>
 *
 * @param eventId       unique per event; consumers use it to ignore duplicate deliveries
 * @param eventVersion  schema version of {@code payload} (see {@link EventType})
 * @param aggregateId   the order, trade, account or instrument the event is about
 * @param correlationId the HTTP request that caused it, to follow one action across logs and services
 */
public record EventEnvelope(UUID eventId, String eventType, int eventVersion, Instant occurredAt,
                            String aggregateType, String aggregateId, String correlationId, JsonNode payload) {}
