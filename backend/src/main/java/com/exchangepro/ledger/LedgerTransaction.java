package com.exchangepro.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.domain.Persistable;

/** Header of a balanced group of ledger entries. Immutable once written (enforced by a database trigger). */
@Entity
@Table(name = "ledger_transactions")
class LedgerTransaction implements Persistable<UUID> {

    @Id
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24, updatable = false)
    private LedgerTransactionType type;

    @Column(name = "reference_id", updatable = false)
    private UUID referenceId;

    @Column(nullable = false, length = 200, updatable = false)
    private String description;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected LedgerTransaction() {
        // for JPA
    }

    LedgerTransaction(LedgerTransactionType type, UUID referenceId, String description, Instant createdAt) {
        this.id = UUID.randomUUID();
        this.type = type;
        this.referenceId = referenceId;
        this.description = description.length() > 200 ? description.substring(0, 200) : description;
        this.createdAt = createdAt;
    }

    @Override
    public UUID getId() { return id; }

    /** Always new: rows are only ever inserted, so save() never needs a SELECT first. */
    @Override
    public boolean isNew() { return true; }

    LedgerTransactionType getType() { return type; }
    UUID getReferenceId() { return referenceId; }
    String getDescription() { return description; }
    Instant getCreatedAt() { return createdAt; }
}
