package com.exchangepro.ledger;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** One line of an account statement. Positive amount = credit to the bucket, negative = debit. */
public record LedgerEntryResponse(UUID entryId, UUID transactionId, LedgerTransactionType type, UUID referenceId,
                                  String description, LedgerBucket bucket,
                                  @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount,
                                  Instant createdAt) {

    static LedgerEntryResponse from(LedgerEntryRepository.StatementRow row) {
        return new LedgerEntryResponse(row.getEntryId(), row.getTransactionId(), row.getType(), row.getReferenceId(),
                row.getDescription(), row.getBucket(), row.getAmount(), row.getCreatedAt());
    }
}
