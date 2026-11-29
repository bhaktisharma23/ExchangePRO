package com.exchangepro.trading;

import com.exchangepro.common.money.Money;
import com.exchangepro.common.persistence.AuditableEntity;
import com.exchangepro.matching.OrderStatus;
import com.exchangepro.matching.OrderType;
import com.exchangepro.matching.RejectReason;
import com.exchangepro.orderbook.Side;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * A user's order as persisted (the source of truth; the engine's book is a fast in-memory copy of the open ones).
 *
 * <p>Quantities always add up: {@code quantity = filled + cancelled + open}. A BUY order carries the cash it
 * still has reserved ({@code reservedAmount}); every fill consumes part of it, and whatever is left when the
 * order finishes is released. The database refuses a finished order that still holds reserved cash.
 */
@Entity(name = "TradingOrder")
@Table(name = "orders")
public class TradingOrder extends AuditableEntity {

    @Id
    private UUID id;

    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Column(nullable = false, length = 20, updatable = false)
    private String symbol;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 4, updatable = false)
    private Side side;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 6, updatable = false)
    private OrderType type;

    @Column(nullable = false, updatable = false)
    private long quantity;

    @Column(name = "limit_price", precision = 19, scale = Money.SCALE, updatable = false)
    private BigDecimal limitPrice;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private OrderStatus status;

    @Column(name = "filled_quantity", nullable = false)
    private long filledQuantity;

    @Column(name = "cancelled_quantity", nullable = false)
    private long cancelledQuantity;

    @Column(name = "filled_notional", nullable = false, precision = 19, scale = Money.SCALE)
    private BigDecimal filledNotional;

    @Column(name = "reserved_amount", nullable = false, precision = 19, scale = Money.SCALE)
    private BigDecimal reservedAmount;

    @Enumerated(EnumType.STRING)
    @Column(name = "reject_reason", length = 40)
    private RejectReason rejectReason;

    @Column(name = "engine_sequence")
    private Long engineSequence;

    @Column(name = "idempotency_key", nullable = false, length = 64, updatable = false)
    private String idempotencyKey;

    @Column(name = "request_fingerprint", nullable = false, length = 64, updatable = false)
    private String requestFingerprint;

    protected TradingOrder() {
        // for JPA
    }

    static TradingOrder create(UUID id, UUID accountId, String symbol, Side side, OrderType type, long quantity,
                               BigDecimal limitPrice, String idempotencyKey, String fingerprint) {
        TradingOrder o = new TradingOrder();
        o.id = id;
        o.accountId = accountId;
        o.symbol = symbol;
        o.side = side;
        o.type = type;
        o.quantity = quantity;
        o.limitPrice = limitPrice == null ? null : Money.normalize(limitPrice);
        o.status = OrderStatus.OPEN;
        o.filledNotional = Money.zero();
        o.reservedAmount = Money.zero();
        o.idempotencyKey = idempotencyKey;
        o.requestFingerprint = fingerprint;
        return o;
    }

    // ------------------------------------------------------------------ state changes

    void accepted(long sequence) {
        this.engineSequence = sequence;
    }

    void addReservation(BigDecimal amount) {
        reservedAmount = Money.normalize(reservedAmount.add(amount));
    }

    /** Removes {@code amount} from this order's reservation (consumed by a fill, or released). */
    void takeReservation(BigDecimal amount) {
        if (reservedAmount.compareTo(amount) < 0) {
            throw new IllegalStateException("Order " + id + " has only " + reservedAmount + " reserved, needs " + amount);
        }
        reservedAmount = Money.normalize(reservedAmount.subtract(amount));
    }

    /** Reservation consumed per share by a fill at {@code tradePrice}: the limit for LIMIT BUYs, else the price. */
    BigDecimal reservationPerShare(BigDecimal tradePrice) {
        return limitPrice != null ? limitPrice : tradePrice;
    }

    void recordFill(long qty, BigDecimal price) {
        if (qty <= 0 || qty > openQuantity()) {
            throw new IllegalStateException("Invalid fill of " + qty + " for order " + id);
        }
        filledQuantity += qty;
        filledNotional = Money.normalize(filledNotional.add(price.multiply(BigDecimal.valueOf(qty))));
        status = filledQuantity == quantity ? OrderStatus.FILLED : OrderStatus.PARTIALLY_FILLED;
    }

    /** Cancels everything still open. The caller has released the reservation first. */
    void cancelRemaining() {
        cancelledQuantity += openQuantity();
        status = OrderStatus.CANCELLED;
    }

    /** The caller has released any reservation first. */
    void reject(RejectReason reason) {
        if (filledQuantity > 0) {
            throw new IllegalStateException("A partially executed order cannot be rejected");
        }
        status = OrderStatus.REJECTED;
        rejectReason = reason;
    }

    // ------------------------------------------------------------------ queries

    public long openQuantity() {
        return status == OrderStatus.REJECTED ? 0 : quantity - filledQuantity - cancelledQuantity;
    }

    public boolean isOpen() {
        return status == OrderStatus.OPEN || status == OrderStatus.PARTIALLY_FILLED;
    }

    public BigDecimal averagePrice() {
        return filledQuantity == 0 ? null
                : filledNotional.divide(BigDecimal.valueOf(filledQuantity), Money.SCALE, Money.ROUNDING);
    }

    public UUID getId() { return id; }
    public UUID getAccountId() { return accountId; }
    public String getSymbol() { return symbol; }
    public Side getSide() { return side; }
    public OrderType getType() { return type; }
    public long getQuantity() { return quantity; }
    public BigDecimal getLimitPrice() { return limitPrice; }
    public OrderStatus getStatus() { return status; }
    public long getFilledQuantity() { return filledQuantity; }
    public long getCancelledQuantity() { return cancelledQuantity; }
    public BigDecimal getFilledNotional() { return filledNotional; }
    public BigDecimal getReservedAmount() { return reservedAmount; }
    public RejectReason getRejectReason() { return rejectReason; }
    public Long getEngineSequence() { return engineSequence; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getRequestFingerprint() { return requestFingerprint; }
}
