package com.exchangepro.ledger;

import com.exchangepro.common.money.Money;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes and reads the double-entry ledger.
 *
 * <p>Double entry means every movement of money is recorded as at least two entries that sum to zero: what one
 * bucket loses, another gains. So money can never appear or vanish because of a bug: the sum of ALL entries is
 * always exactly zero, and every account balance can be recomputed from its entries. The rule is checked here
 * and again by a database trigger at commit.
 *
 * <p>The ledger only records. Balances on {@code accounts} are updated by the account module in the SAME
 * transaction, which is why {@link #post} requires an existing transaction.
 */
@Service
public class LedgerService {

    private final LedgerTransactionRepository transactions;
    private final LedgerEntryRepository entries;
    private final Clock clock;

    public LedgerService(LedgerTransactionRepository transactions, LedgerEntryRepository entries, Clock clock) {
        this.transactions = transactions;
        this.entries = entries;
        this.clock = clock;
    }

    /**
     * Records one balanced ledger transaction. Zero amounts are skipped.
     *
     * @throws IllegalArgumentException if the postings do not sum to zero or are malformed
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID post(LedgerTransactionType type, UUID referenceId, String description, List<Posting> postings) {
        List<Posting> nonZero = new ArrayList<>();
        BigDecimal sum = BigDecimal.ZERO;
        for (Posting p : postings) {
            if ((p.bucket() == LedgerBucket.SYSTEM_FUNDING) != (p.accountId() == null)) {
                throw new IllegalArgumentException("Only SYSTEM_FUNDING postings have no account");
            }
            if (p.amount().compareTo(Money.normalize(p.amount())) != 0) {
                throw new IllegalArgumentException("Amount has more than " + Money.SCALE + " decimals: " + p.amount());
            }
            if (p.amount().signum() != 0) {
                nonZero.add(p);
                sum = sum.add(p.amount());
            }
        }
        if (sum.signum() != 0) {
            throw new IllegalArgumentException("Ledger transaction does not balance: sum is " + sum);
        }
        if (nonZero.size() < 2) {
            throw new IllegalArgumentException("A ledger transaction needs at least two non-zero entries");
        }
        Instant now = Instant.now(clock);
        LedgerTransaction tx = transactions.save(new LedgerTransaction(type, referenceId, description, now));
        entries.saveAll(nonZero.stream().map(p -> new LedgerEntry(tx.getId(), p, now)).toList());
        return tx.getId();
    }

    @Transactional(readOnly = true)
    public Page<LedgerEntryResponse> statement(UUID accountId, Pageable pageable) {
        return entries.statement(accountId, pageable).map(LedgerEntryResponse::from);
    }

    /** Balance of every (account, bucket) as recomputed from the entries. Key: account id (null = system). */
    @Transactional(readOnly = true)
    public LedgerTotals totals() {
        Map<UUID, Map<LedgerBucket, BigDecimal>> byAccount = entries.balancesByAccountAndBucket().stream()
                .filter(b -> b.getAccountId() != null)
                .collect(Collectors.groupingBy(LedgerEntryRepository.BucketBalance::getAccountId,
                        Collectors.toMap(LedgerEntryRepository.BucketBalance::getBucket,
                                LedgerEntryRepository.BucketBalance::getTotal)));
        BigDecimal systemFunding = entries.balancesByAccountAndBucket().stream()
                .filter(b -> b.getBucket() == LedgerBucket.SYSTEM_FUNDING)
                .map(LedgerEntryRepository.BucketBalance::getTotal)
                .findFirst().orElse(BigDecimal.ZERO);
        return new LedgerTotals(byAccount, systemFunding, entries.grandTotal(), entries.countUnbalancedTransactions());
    }

    /**
     * @param grandTotal            sum of every entry ever written; must be exactly zero
     * @param unbalancedTransactions number of ledger transactions whose entries do not sum to zero; must be 0
     */
    public record LedgerTotals(Map<UUID, Map<LedgerBucket, BigDecimal>> byAccount, BigDecimal systemFunding,
                               BigDecimal grandTotal, long unbalancedTransactions) {

        public BigDecimal balance(UUID accountId, LedgerBucket bucket) {
            return byAccount.getOrDefault(accountId, Map.of()).getOrDefault(bucket, BigDecimal.ZERO);
        }
    }
}
