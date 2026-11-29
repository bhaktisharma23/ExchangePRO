package com.exchangepro.ledger;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface LedgerEntryRepository extends JpaRepository<LedgerEntry, UUID> {

    /** A statement line: the entry joined with its transaction header. */
    interface StatementRow {
        UUID getEntryId();
        UUID getTransactionId();
        LedgerTransactionType getType();
        UUID getReferenceId();
        String getDescription();
        LedgerBucket getBucket();
        BigDecimal getAmount();
        Instant getCreatedAt();
    }

    @Query(value = """
            select e.id as entryId, t.id as transactionId, t.type as type, t.referenceId as referenceId,
                   t.description as description, e.bucket as bucket, e.amount as amount, e.createdAt as createdAt
            from LedgerEntry e, LedgerTransaction t
            where e.transactionId = t.id and e.accountId = :accountId
            order by e.createdAt desc, e.id
            """,
            countQuery = "select count(e) from LedgerEntry e where e.accountId = :accountId")
    Page<StatementRow> statement(UUID accountId, Pageable pageable);

    /** Per account and bucket: the balance implied by the ledger. */
    interface BucketBalance {
        UUID getAccountId();
        LedgerBucket getBucket();
        BigDecimal getTotal();
    }

    @Query("select e.accountId as accountId, e.bucket as bucket, sum(e.amount) as total "
            + "from LedgerEntry e group by e.accountId, e.bucket")
    List<BucketBalance> balancesByAccountAndBucket();

    @Query("select coalesce(sum(e.amount), 0) from LedgerEntry e")
    BigDecimal grandTotal();

    @Query(value = "select count(*) from (select transaction_id from ledger_entries group by transaction_id "
            + "having sum(amount) <> 0) unbalanced", nativeQuery = true)
    long countUnbalancedTransactions();
}
