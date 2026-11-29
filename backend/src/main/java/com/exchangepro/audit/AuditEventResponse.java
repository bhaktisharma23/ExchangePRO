package com.exchangepro.audit;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record AuditEventResponse(UUID id, Instant occurredAt, UUID actorUserId, UUID accountId, AuditAction action,
                                 String entityType, UUID entityId, String correlationId, Map<String, Object> details) {

    static AuditEventResponse from(AuditEvent e) {
        return new AuditEventResponse(e.getId(), e.getOccurredAt(), e.getActorUserId(), e.getAccountId(),
                e.getAction(), e.getEntityType(), e.getEntityId(), e.getCorrelationId(), e.getDetails());
    }
}
