package com.exchangepro.trading;

import com.exchangepro.matching.OrderStatus;
import com.exchangepro.orderbook.Side;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface OrderRepository extends JpaRepository<TradingOrder, UUID> {

    List<OrderStatus> OPEN = List.of(OrderStatus.OPEN, OrderStatus.PARTIALLY_FILLED);

    Optional<TradingOrder> findByAccountIdAndIdempotencyKey(UUID accountId, String idempotencyKey);

    Optional<TradingOrder> findByIdAndAccountId(UUID id, UUID accountId);

    Page<TradingOrder> findByAccountIdAndStatusIn(UUID accountId, Collection<OrderStatus> statuses, Pageable pageable);

    Page<TradingOrder> findByAccountIdAndSymbolAndStatusIn(UUID accountId, String symbol,
                                                          Collection<OrderStatus> statuses, Pageable pageable);

    /** Open orders of one instrument in time priority: exactly what the in-memory book must contain. */
    List<TradingOrder> findBySymbolAndStatusInOrderByEngineSequence(String symbol, Collection<OrderStatus> statuses);

    List<TradingOrder> findByAccountIdAndSymbolAndStatusIn(UUID accountId, String symbol,
                                                          Collection<OrderStatus> statuses);

    /** Per account: cash reserved by its open BUY orders (reconciliation). */
    interface ReservedByAccount {
        UUID getAccountId();
        BigDecimal getTotal();
    }

    @Query("select o.accountId as accountId, sum(o.reservedAmount) as total from TradingOrder o "
            + "where o.status in :statuses group by o.accountId")
    List<ReservedByAccount> reservedCashByAccount(Collection<OrderStatus> statuses);

    /** Per account and symbol: shares locked by open SELL orders (reconciliation). */
    interface ReservedShares {
        UUID getAccountId();
        String getSymbol();
        Long getTotal();
    }

    @Query("select o.accountId as accountId, o.symbol as symbol, "
            + "sum(o.quantity - o.filledQuantity - o.cancelledQuantity) as total from TradingOrder o "
            + "where o.status in :statuses and o.side = :side group by o.accountId, o.symbol")
    List<ReservedShares> reservedSharesByAccount(Collection<OrderStatus> statuses, Side side);
}
