package com.exchangepro.ledger;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One line of a ledger transaction: {@code amount} (positive = credit, negative = debit) applied to one bucket.
 *
 * @param accountId the trading account, or null for {@link LedgerBucket#SYSTEM_FUNDING}
 */
public record Posting(UUID accountId, LedgerBucket bucket, BigDecimal amount) {

    public static Posting credit(UUID accountId, LedgerBucket bucket, BigDecimal amount) {
        return new Posting(accountId, bucket, amount);
    }

    public static Posting debit(UUID accountId, LedgerBucket bucket, BigDecimal amount) {
        return new Posting(accountId, bucket, amount.negate());
    }
}
