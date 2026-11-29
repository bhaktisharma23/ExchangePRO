package com.exchangepro.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.domain.Persistable;

/** One audit record. Append-only: a database trigger rejects UPDATE and DELETE. */
@Entity
@Table(name = "audit_log")
class AuditEvent implements Persistable<UUID> {

    @Id
    private UUID id;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    @Column(name = "actor_user_id", updatable = false)
    private UUID actorUserId;

    @Column(name = "account_id", updatable = false)
    private UUID accountId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 48, updatable = false)
    private AuditAction action;

    @Column(name = "entity_type", nullable = false, length = 32, updatable = false)
    private String entityType;

    @Column(name = "entity_id", updatable = false)
    private UUID entityId;

    @Column(name = "correlation_id", length = 64, updatable = false)
    private String correlationId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, updatable = false, columnDefinition = "jsonb")
    private Map<String, Object> details;

    protected AuditEvent() {
        // for JPA
    }

    AuditEvent(Instant occurredAt, UUID actorUserId, UUID accountId, AuditAction action, String entityType,
               UUID entityId, String correlationId, Map<String, Object> details) {
        this.id = UUID.randomUUID();
        this.occurredAt = occurredAt;
        this.actorUserId = actorUserId;
        this.accountId = accountId;
        this.action = action;
        this.entityType = entityType;
        this.entityId = entityId;
        this.correlationId = correlationId;
        this.details = details;
    }

    @Override
    public UUID getId() { return id; }

    @Override
    public boolean isNew() { return true; }

    Instant getOccurredAt() { return occurredAt; }
    UUID getActorUserId() { return actorUserId; }
    UUID getAccountId() { return accountId; }
    AuditAction getAction() { return action; }
    String getEntityType() { return entityType; }
    UUID getEntityId() { return entityId; }
    String getCorrelationId() { return correlationId; }
    Map<String, Object> getDetails() { return details; }
}
