package com.exchangepro.notification;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.domain.Persistable;

/** A message for one account, created from an order event. */
@Entity
@Table(name = "notifications")
public class Notification implements Persistable<UUID> {

    public enum Type { ORDER_FILLED, ORDER_PARTIALLY_FILLED, ORDER_CANCELLED, ORDER_REJECTED }

    @Id
    private UUID id;

    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Column(name = "event_id", nullable = false, updatable = false)
    private UUID eventId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32, updatable = false)
    private Type type;

    @Column(nullable = false, length = 120, updatable = false)
    private String title;

    @Column(nullable = false, length = 500, updatable = false)
    private String message;

    @Column(name = "order_id", updatable = false)
    private UUID orderId;

    @Column(length = 20, updatable = false)
    private String symbol;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "read_at")
    private Instant readAt;

    @jakarta.persistence.Transient
    private boolean isNew;

    protected Notification() {
        // for JPA
    }

    Notification(UUID accountId, UUID eventId, Type type, String title, String message, UUID orderId, String symbol,
                 Instant createdAt) {
        this.id = UUID.randomUUID();
        this.accountId = accountId;
        this.eventId = eventId;
        this.type = type;
        this.title = title;
        this.message = message.length() > 500 ? message.substring(0, 500) : message;
        this.orderId = orderId;
        this.symbol = symbol;
        this.createdAt = createdAt;
        this.isNew = true;
    }

    void markRead(Instant now) {
        if (readAt == null) {
            readAt = now;
        }
    }

    @Override
    public UUID getId() { return id; }

    @Override
    public boolean isNew() { return isNew; }

    public UUID getAccountId() { return accountId; }
    public UUID getEventId() { return eventId; }
    public Type getType() { return type; }
    public String getTitle() { return title; }
    public String getMessage() { return message; }
    public UUID getOrderId() { return orderId; }
    public String getSymbol() { return symbol; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getReadAt() { return readAt; }
}
