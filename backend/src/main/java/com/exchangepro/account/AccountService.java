package com.exchangepro.account;

import com.exchangepro.audit.AuditAction;
import com.exchangepro.audit.AuditService;
import com.exchangepro.common.error.ResourceNotFoundException;
import com.exchangepro.common.money.Money;
import com.exchangepro.ledger.LedgerBucket;
import com.exchangepro.ledger.LedgerTransactionType;
import com.exchangepro.ledger.LedgerService;
import com.exchangepro.ledger.Posting;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The ONLY code that changes account balances. Every change:
 * <ol>
 *   <li>runs inside the caller's transaction ({@link Propagation#MANDATORY}), on an account row the caller has
 *       locked with {@link #lockForUpdate},</li>
 *   <li>updates the balance on the {@code accounts} row (fast to read), and</li>
 *   <li>writes the matching balanced double-entry ledger transaction (the permanent, explainable record).</li>
 * </ol>
 * Both writes commit or roll back together, so the balance and the ledger can never disagree.
 */
@Service
public class AccountService {

    private static final Logger log = LoggerFactory.getLogger(AccountService.class);

    private final AccountRepository accountRepository;
    private final AccountProperties properties;
    private final LedgerService ledger;
    private final AuditService audit;

    public AccountService(AccountRepository accountRepository, AccountProperties properties, LedgerService ledger,
                          AuditService audit) {
        this.accountRepository = accountRepository;
        this.properties = properties;
        this.ledger = ledger;
        this.audit = audit;
    }

    // ------------------------------------------------------------------ opening

    /**
     * Opens the trading account for a newly registered user with the configured virtual opening balance.
     *
     * <p>{@link Propagation#MANDATORY}: must be called inside the caller's transaction (registration), so the
     * user, the account and its opening ledger entry are created atomically.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public AccountResponse openAccount(UUID userId) {
        Account account = open(userId, AccountKind.USER, properties.initialBalance());
        log.info("Opened virtual account {} for user {} with opening balance {} {}",
                account.getId(), userId, account.getAvailableBalance(), account.getCurrency());
        return AccountResponse.from(account);
    }

    /** Opens the system market-maker account (see the marketmaker module). */
    @Transactional(propagation = Propagation.MANDATORY)
    public Account openMarketMakerAccount(UUID systemUserId, BigDecimal cash) {
        return open(systemUserId, AccountKind.MARKET_MAKER, cash);
    }

    private Account open(UUID userId, AccountKind kind, BigDecimal openingBalance) {
        if (openingBalance.signum() < 0) {
            throw new IllegalArgumentException("opening balance must not be negative");
        }
        Account account = accountRepository.saveAndFlush(Account.open(userId, kind));
        BigDecimal amount = Money.normalize(openingBalance);
        if (amount.signum() > 0) {
            account.creditAvailable(amount);
            ledger.post(LedgerTransactionType.OPENING_BALANCE, account.getId(), "Virtual opening balance",
                    List.of(Posting.debit(null, LedgerBucket.SYSTEM_FUNDING, amount),
                            Posting.credit(account.getId(), LedgerBucket.CASH_AVAILABLE, amount)));
        }
        audit.record(AuditAction.ACCOUNT_OPENED, userId, account.getId(), "ACCOUNT", account.getId(),
                Map.of("kind", kind, "openingBalance", amount.toPlainString()));
        return account;
    }

    // ------------------------------------------------------------------ queries

    @Transactional(readOnly = true)
    public AccountResponse getAccountForUser(UUID userId) {
        return AccountResponse.from(loadForUser(userId));
    }

    /** The trading account id of a user (404 if the user has none, e.g. an admin). */
    @Transactional(readOnly = true)
    public UUID accountIdForUser(UUID userId) {
        return loadForUser(userId).getId();
    }

    /** The user's trading account id, or empty for users without one (administrators). */
    @Transactional(readOnly = true)
    public Optional<UUID> findAccountIdForUser(UUID userId) {
        return accountRepository.findByUserId(userId).map(Account::getId);
    }

    @Transactional(readOnly = true)
    public Optional<Account> findMarketMakerAccount() {
        return accountRepository.findFirstByKind(AccountKind.MARKET_MAKER);
    }

    @Transactional(readOnly = true)
    public Optional<Account> findById(UUID accountId) {
        return accountRepository.findById(accountId);
    }

    @Transactional(readOnly = true)
    public List<Account> allAccounts() {
        return accountRepository.findAllByOrderById();
    }

    private Account loadForUser(UUID userId) {
        return accountRepository.findByUserId(userId)
                .orElseThrow(() -> new ResourceNotFoundException("Trading account for user", userId));
    }

    // ------------------------------------------------------------------ locking

    /**
     * Locks the given accounts ({@code SELECT ... FOR UPDATE}) for the rest of the current transaction.
     *
     * <p><b>Deadlock prevention:</b> rows are always locked in ascending id order. A deadlock needs two
     * transactions that each hold a lock the other wants (T1 has A and waits for B, T2 has B and waits for A).
     * If everyone takes locks in the same global order, nobody can hold a "later" lock while waiting for an
     * "earlier" one, so that cycle is impossible.
     *
     * @return the locked accounts by id (iteration order = locking order)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<UUID, Account> lockForUpdate(Collection<UUID> accountIds) {
        Map<UUID, Account> locked = new LinkedHashMap<>();
        accountIds.stream().distinct().sorted().forEach(id -> locked.put(id,
                accountRepository.findByIdForUpdate(id)
                        .orElseThrow(() -> new ResourceNotFoundException("Trading account", id))));
        return locked;
    }

    // ------------------------------------------------------------------ balance changes

    /** Available to reserved, for a new BUY order. The caller has checked the available balance under lock. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reserveFunds(Account account, BigDecimal amount, UUID orderId) {
        if (amount.signum() == 0) {
            return;
        }
        account.reserve(amount);
        ledger.post(LedgerTransactionType.ORDER_RESERVE, orderId, "Funds reserved for BUY order",
                List.of(Posting.debit(account.getId(), LedgerBucket.CASH_AVAILABLE, amount),
                        Posting.credit(account.getId(), LedgerBucket.CASH_RESERVED, amount)));
    }

    /** Reserved back to available: cancellation, rejection, or money left over when an order finishes. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseFunds(Account account, BigDecimal amount, UUID orderId, String reason) {
        if (amount.signum() == 0) {
            return;
        }
        account.release(amount);
        ledger.post(LedgerTransactionType.ORDER_RELEASE, orderId, "Reserved funds released: " + reason,
                List.of(Posting.debit(account.getId(), LedgerBucket.CASH_RESERVED, amount),
                        Posting.credit(account.getId(), LedgerBucket.CASH_AVAILABLE, amount)));
    }

    /**
     * Cash leg of one trade.
     *
     * <pre>
     *   buyer  CASH_RESERVED   - consumed     (what the BUY order had reserved for these shares)
     *   buyer  CASH_AVAILABLE  + consumed - cost   (price improvement: bought cheaper than the limit)
     *   seller CASH_AVAILABLE  + cost
     *   ------------------------------------------
     *   sum                      0
     * </pre>
     *
     * @param consumed reservation used up by this fill: quantity x the BUY order's limit price (or x the trade
     *                 price for a market order)
     * @param cost     quantity x trade price, paid to the seller
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void settleTrade(Account buyer, Account seller, BigDecimal consumed, BigDecimal cost, UUID tradeId,
                            String description) {
        BigDecimal improvement = consumed.subtract(cost);
        if (improvement.signum() < 0) {
            throw new IllegalStateException("A buyer can never pay more than it reserved");
        }
        buyer.consumeReserved(consumed);
        if (improvement.signum() > 0) {
            buyer.creditAvailable(improvement);
        }
        seller.creditAvailable(cost);
        ledger.post(LedgerTransactionType.TRADE_SETTLEMENT, tradeId, description,
                List.of(Posting.debit(buyer.getId(), LedgerBucket.CASH_RESERVED, consumed),
                        Posting.credit(buyer.getId(), LedgerBucket.CASH_AVAILABLE, improvement),
                        Posting.credit(seller.getId(), LedgerBucket.CASH_AVAILABLE, cost)));
    }
}
