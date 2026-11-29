package com.exchangepro.account;

import com.exchangepro.common.money.Money;
import com.exchangepro.common.persistence.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * A virtual-money trading account.
 *
 * <p>The account references the user by id only (no {@code @ManyToOne User}) to keep the account and user
 * modules independent.
 *
 * <p>Balances change ONLY through the package-private methods below, which are called ONLY by
 * {@link AccountService}, which always writes the matching double-entry ledger transaction in the same database
 * transaction. Each method refuses to make a balance negative, and the database has the same rule as a CHECK
 * constraint.
 */
@Entity
@Table(name = "accounts")
public class Account extends AuditableEntity {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(nullable = false, length = 3, updatable = false)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16, updatable = false)
    private AccountKind kind;

    @Column(name = "available_balance", nullable = false, precision = 19, scale = Money.SCALE)
    private BigDecimal availableBalance;

    @Column(name = "reserved_balance", nullable = false, precision = 19, scale = Money.SCALE)
    private BigDecimal reservedBalance;

    protected Account() {
        // for JPA
    }

    /** Opens an EMPTY account; the opening balance is credited through the ledger by {@link AccountService}. */
    static Account open(UUID userId, AccountKind kind) {
        Account account = new Account();
        account.id = UUID.randomUUID();
        account.userId = userId;
        account.currency = Money.CURRENCY_INR;
        account.kind = kind;
        account.availableBalance = Money.zero();
        account.reservedBalance = Money.zero();
        return account;
    }

    // ------------------------------------------------------------------ balance changes (package-private)

    /** Credits available cash (opening balance, sale proceeds, price improvement). */
    void creditAvailable(BigDecimal amount) {
        requirePositive(amount);
        availableBalance = Money.normalize(availableBalance.add(amount));
    }

    /** Moves cash from available to reserved. Refuses if not enough is available (no double spending). */
    void reserve(BigDecimal amount) {
        requirePositive(amount);
        if (availableBalance.compareTo(amount) < 0) {
            throw new IllegalStateException("Insufficient available balance on account " + id);
        }
        availableBalance = Money.normalize(availableBalance.subtract(amount));
        reservedBalance = Money.normalize(reservedBalance.add(amount));
    }

    /** Moves reserved cash back to available. */
    void release(BigDecimal amount) {
        consumeReserved(amount);
        availableBalance = Money.normalize(availableBalance.add(amount));
    }

    /** Removes reserved cash (it is paid to a seller). */
    void consumeReserved(BigDecimal amount) {
        requirePositive(amount);
        if (reservedBalance.compareTo(amount) < 0) {
            throw new IllegalStateException("Reserved balance on account " + id + " is smaller than " + amount);
        }
        reservedBalance = Money.normalize(reservedBalance.subtract(amount));
    }

    private static void requirePositive(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("amount must be positive");
        }
    }

    // ------------------------------------------------------------------ getters

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getCurrency() {
        return currency;
    }

    public AccountKind getKind() {
        return kind;
    }

    public BigDecimal getAvailableBalance() {
        return availableBalance;
    }

    public BigDecimal getReservedBalance() {
        return reservedBalance;
    }

    /** Available + reserved: everything the user owns in cash. */
    public BigDecimal getTotalBalance() {
        return availableBalance.add(reservedBalance);
    }
}
