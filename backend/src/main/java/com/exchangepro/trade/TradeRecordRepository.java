package com.exchangepro.trade;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface TradeRecordRepository extends JpaRepository<TradeRecord, UUID> {

    /** One row per (trade, side the account took). A trade between two of the same account's orders gives two. */
    interface FillRow {
        UUID getTradeId();
        UUID getOrderId();
        String getSymbol();
        String getSide();
        BigDecimal getPrice();
        long getQuantity();
        boolean getTaker();
        Instant getExecutedAt();
    }

    String FILLS = """
            select id as trade_id, buy_order_id as order_id, symbol, 'BUY' as side, price, quantity,
                   (taker_side = 'BUY') as taker, executed_at
            from trades where buy_account_id = :accountId
              and (:symbol = '' or symbol = :symbol)
              and (:orderId = '' or cast(buy_order_id as varchar) = :orderId)
            union all
            select id, sell_order_id, symbol, 'SELL', price, quantity, (taker_side = 'SELL'), executed_at
            from trades where sell_account_id = :accountId
              and (:symbol = '' or symbol = :symbol)
              and (:orderId = '' or cast(sell_order_id as varchar) = :orderId)
            """;

    /** {@code symbol} and {@code orderId} use "" for "any" (non-null parameters keep native SQL simple). */
    @Query(value = "select * from (" + FILLS + ") fills order by executed_at desc, trade_id, side",
            countQuery = "select count(*) from (" + FILLS + ") fills",
            nativeQuery = true)
    Page<FillRow> fills(UUID accountId, String symbol, String orderId, Pageable pageable);

    List<TradeRecord> findBySymbolOrderByEngineSequence(String symbol);

    List<TradeRecord> findBySymbolOrderByEngineSequenceDesc(String symbol, org.springframework.data.domain.Pageable page);

    long countBySymbol(String symbol);
}
