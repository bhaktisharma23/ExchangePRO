package com.exchangepro.ledger;

import com.exchangepro.common.money.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.domain.Persistable;

/** One debit or credit. Immutable once written (enforced by a database trigger). */
@Entity
@Table(name = "ledger_entries")
class LedgerEntry implements Persistable<UUID> {

    @Id
    private UUID id;

    @Column(name = "transaction_id", nullable = false, updatable = false)
    private UUID transactionId;

    @Column(name = "account_id", updatable = false)
    private UUID accountId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16, updatable = false)
    private LedgerBucket bucket;

    @Column(nullable = false, precision = 19, scale = Money.SCALE, updatable = false)
    private BigDecimal amount;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected LedgerEntry() {
        // for JPA
    }

    LedgerEntry(UUID transactionId, Posting posting, Instant createdAt) {
        this.id = UUID.randomUUID();
        this.transactionId = transactionId;
        this.accountId = posting.accountId();
        this.bucket = posting.bucket();
        this.amount = Money.normalize(posting.amount());
        this.createdAt = createdAt;
    }

    @Override
    public UUID getId() { return id; }

    @Override
    public boolean isNew() { return true; }

    UUID getTransactionId() { return transactionId; }
    UUID getAccountId() { return accountId; }
    LedgerBucket getBucket() { return bucket; }
    BigDecimal getAmount() { return amount; }
    Instant getCreatedAt() { return createdAt; }
}
