package com.exchangepro.trade;

import com.exchangepro.common.money.Money;
import com.exchangepro.matching.Trade;
import com.exchangepro.orderbook.Side;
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

/**
 * A settled execution, immutable. The primary key is the engine's trade id and {@code (symbol, engine_sequence)}
 * is unique, so the same engine trade can never be settled (inserted) twice.
 */
@Entity
@Table(name = "trades")
public class TradeRecord implements Persistable<UUID> {

    @Id
    private UUID id;

    @Column(nullable = false, length = 20, updatable = false)
    private String symbol;

    @Column(nullable = false, precision = 19, scale = Money.SCALE, updatable = false)
    private BigDecimal price;

    @Column(nullable = false, updatable = false)
    private long quantity;

    @Column(name = "buy_order_id", nullable = false, updatable = false)
    private UUID buyOrderId;

    @Column(name = "sell_order_id", nullable = false, updatable = false)
    private UUID sellOrderId;

    @Column(name = "buy_account_id", nullable = false, updatable = false)
    private UUID buyAccountId;

    @Column(name = "sell_account_id", nullable = false, updatable = false)
    private UUID sellAccountId;

    @Enumerated(EnumType.STRING)
    @Column(name = "taker_side", nullable = false, length = 4, updatable = false)
    private Side takerSide;

    @Column(name = "engine_sequence", nullable = false, updatable = false)
    private long engineSequence;

    @Column(name = "executed_at", nullable = false, updatable = false)
    private Instant executedAt;

    protected TradeRecord() {
        // for JPA
    }

    static TradeRecord from(Trade t) {
        TradeRecord r = new TradeRecord();
        r.id = t.tradeId();
        r.symbol = t.symbol();
        r.price = Money.normalize(t.price());
        r.quantity = t.quantity();
        r.buyOrderId = t.buyOrderId();
        r.sellOrderId = t.sellOrderId();
        r.buyAccountId = t.buyOwnerId();
        r.sellAccountId = t.sellOwnerId();
        r.takerSide = t.takerSide();
        r.engineSequence = t.sequence();
        r.executedAt = t.executedAt();
        return r;
    }

    @Override
    public UUID getId() { return id; }

    /** Trades are only ever inserted; a second insert of the same id fails on the primary key. */
    @Override
    public boolean isNew() { return true; }

    public String getSymbol() { return symbol; }
    public BigDecimal getPrice() { return price; }
    public long getQuantity() { return quantity; }
    public UUID getBuyOrderId() { return buyOrderId; }
    public UUID getSellOrderId() { return sellOrderId; }
    public UUID getBuyAccountId() { return buyAccountId; }
    public UUID getSellAccountId() { return sellAccountId; }
    public Side getTakerSide() { return takerSide; }
    public long getEngineSequence() { return engineSequence; }
    public Instant getExecutedAt() { return executedAt; }
}
