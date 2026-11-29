package com.exchangepro.portfolio;

import com.exchangepro.common.money.Money;
import com.exchangepro.common.persistence.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * Shares of one instrument held by one account.
 *
 * <h2>Cost basis and average price</h2>
 * Instead of storing a rounded average price, the position stores {@code costBasis}: the exact total cost of the
 * shares still held. The average price is derived ({@code costBasis / quantity}). This avoids rounding drift
 * that would build up if a rounded average were updated on every trade.
 * <ul>
 *   <li><b>Buy</b> q at p: quantity += q, costBasis += q x p.</li>
 *   <li><b>Sell</b> q at p (average cost method): the shares sold carry their proportional share of the cost,
 *       {@code costBasis x q / quantity}. Realized P&amp;L += proceeds - that cost. The average price of the
 *       remaining shares does not change. Selling the last share removes exactly all remaining cost.</li>
 * </ul>
 *
 * <h2>Reservation</h2>
 * {@code reservedQuantity} shares are locked by open SELL orders. Only {@code quantity - reservedQuantity}
 * can be offered in a new SELL order, so the same share can never be sold twice (no overselling) and quantity
 * can never go negative (no short selling).
 */
@Entity
@Table(name = "positions")
public class Position extends AuditableEntity {

    @Id
    private UUID id;

    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Column(nullable = false, length = 20, updatable = false)
    private String symbol;

    @Column(nullable = false)
    private long quantity;

    @Column(name = "reserved_quantity", nullable = false)
    private long reservedQuantity;

    @Column(name = "cost_basis", nullable = false, precision = 19, scale = Money.SCALE)
    private BigDecimal costBasis;

    @Column(name = "realized_pnl", nullable = false, precision = 19, scale = Money.SCALE)
    private BigDecimal realizedPnl;

    protected Position() {
        // for JPA
    }

    static Position empty(UUID accountId, String symbol) {
        Position p = new Position();
        p.id = UUID.randomUUID();
        p.accountId = accountId;
        p.symbol = symbol;
        p.costBasis = Money.zero();
        p.realizedPnl = Money.zero();
        return p;
    }

    public long availableQuantity() {
        return quantity - reservedQuantity;
    }

    void reserve(long qty) {
        requirePositive(qty);
        if (availableQuantity() < qty) {
            throw new IllegalStateException("Not enough unreserved shares of " + symbol);
        }
        reservedQuantity += qty;
    }

    void release(long qty) {
        requirePositive(qty);
        if (reservedQuantity < qty) {
            throw new IllegalStateException("Cannot release more shares than are reserved");
        }
        reservedQuantity -= qty;
    }

    void buy(long qty, BigDecimal price) {
        requirePositive(qty);
        quantity += qty;
        costBasis = Money.normalize(costBasis.add(price.multiply(BigDecimal.valueOf(qty))));
    }

    /**
     * Sells {@code qty} RESERVED shares at {@code price}.
     *
     * @return the realized profit or loss of this sale
     */
    BigDecimal sellReserved(long qty, BigDecimal price) {
        requirePositive(qty);
        if (reservedQuantity < qty) {
            throw new IllegalStateException("Only reserved shares can be sold");
        }
        BigDecimal costOfSold = qty == quantity
                ? costBasis
                : costBasis.multiply(BigDecimal.valueOf(qty))
                        .divide(BigDecimal.valueOf(quantity), Money.SCALE, Money.ROUNDING);
        BigDecimal proceeds = price.multiply(BigDecimal.valueOf(qty));
        BigDecimal pnl = Money.normalize(proceeds.subtract(costOfSold));
        quantity -= qty;
        reservedQuantity -= qty;
        costBasis = quantity == 0 ? Money.zero() : Money.normalize(costBasis.subtract(costOfSold));
        realizedPnl = Money.normalize(realizedPnl.add(pnl));
        return pnl;
    }

    private static void requirePositive(long qty) {
        if (qty <= 0) {
            throw new IllegalArgumentException("quantity must be positive");
        }
    }

    /** Average purchase price of the shares held, or null when nothing is held. */
    public BigDecimal averagePrice() {
        return quantity == 0 ? null
                : costBasis.divide(BigDecimal.valueOf(quantity), Money.SCALE, Money.ROUNDING);
    }

    public UUID getId() { return id; }
    public UUID getAccountId() { return accountId; }
    public String getSymbol() { return symbol; }
    public long getQuantity() { return quantity; }
    public long getReservedQuantity() { return reservedQuantity; }
    public BigDecimal getCostBasis() { return costBasis; }
    public BigDecimal getRealizedPnl() { return realizedPnl; }
}
