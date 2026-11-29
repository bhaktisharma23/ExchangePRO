package com.exchangepro.leaderboard;

import com.exchangepro.common.money.Money;
import com.exchangepro.portfolio.PortfolioResponse;
import com.exchangepro.portfolio.PortfolioResponse.Holding;
import com.exchangepro.portfolio.PortfolioService;
import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The current user's own trading statistics. Only ever computed for, and returned to, that user. */
@Service
public class PerformanceService {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final JdbcTemplate jdbc;
    private final PortfolioService portfolio;
    private final LeaderboardService leaderboard;

    public PerformanceService(JdbcTemplate jdbc, PortfolioService portfolio, LeaderboardService leaderboard) {
        this.jdbc = jdbc;
        this.portfolio = portfolio;
        this.leaderboard = leaderboard;
    }

    /**
     * @param returnAmount     total equity minus starting capital (realized + unrealized, at SIMULATED prices)
     * @param fillRatePercent  share of placed orders that executed at least partly
     * @param makerSharePercent share of fills where the user's order was resting in the book
     */
    public record Performance(
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal startingCapital,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal totalEquity,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal returnAmount,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal returnPercent,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal realizedPnl,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal unrealizedPnl,
            long ordersPlaced, long ordersFilled, long ordersPartiallyFilled, long ordersCancelled,
            long ordersRejected, long openOrders,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal fillRatePercent,
            long trades, long buyTrades, long sellTrades,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal turnover,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal makerSharePercent,
            long instrumentsTraded, String bestHolding, String worstHolding,
            Integer rank, int rankedTraders) {}

    @Transactional(readOnly = true)
    public Performance forUser(UUID userId, UUID accountId) {
        PortfolioResponse p = portfolio.portfolio(userId);

        BigDecimal starting = Money.normalize(jdbc.queryForObject("""
                select coalesce(sum(e.amount), 0) from ledger_entries e join ledger_transactions t on t.id = e.transaction_id
                where e.account_id = ? and t.type = 'OPENING_BALANCE'
                """, BigDecimal.class, accountId));

        Map<String, Long> byStatus = new java.util.HashMap<>();
        jdbc.query("select status, count(*) from orders where account_id = ? group by status",
                rs -> { byStatus.put(rs.getString(1), rs.getLong(2)); }, accountId);
        long placed = byStatus.values().stream().mapToLong(Long::longValue).sum();
        long filled = byStatus.getOrDefault("FILLED", 0L);
        long partial = byStatus.getOrDefault("PARTIALLY_FILLED", 0L);
        long executedAtLeastPartly = jdbc.queryForObject(
                "select count(*) from orders where account_id = ? and filled_quantity > 0", Long.class, accountId);

        Map<String, Object> t = jdbc.queryForMap("""
                select count(*) as trades,
                       count(*) filter (where side = 'BUY') as buys,
                       count(*) filter (where side = 'SELL') as sells,
                       coalesce(sum(price * quantity), 0) as turnover,
                       count(*) filter (where not taker) as maker,
                       count(distinct symbol) as instruments
                from (select 'BUY' as side, price, quantity, symbol, taker_side = 'BUY' as taker from trades where buy_account_id = ?
                      union all
                      select 'SELL', price, quantity, symbol, taker_side = 'SELL' from trades where sell_account_id = ?) fills
                """, accountId, accountId);
        long trades = ((Number) t.get("trades")).longValue();

        BigDecimal equity = p.totalEquity() != null ? p.totalEquity()
                : Money.normalize(p.availableCash().add(p.reservedCash()).add(p.investedCost())); // prices missing: at cost
        BigDecimal ret = Money.normalize(equity.subtract(starting));
        Comparator<Holding> byPct = Comparator.comparing(h -> h.unrealizedPnlPercent() == null ? BigDecimal.ZERO
                : h.unrealizedPnlPercent());
        var ranked = p.holdings().stream().filter(h -> h.unrealizedPnlPercent() != null).sorted(byPct).toList();
        LeaderboardService.Standing standing = leaderboard.ranking().byAccount().get(accountId);

        return new Performance(starting, equity, ret, percent(ret, starting), p.realizedPnl(), p.unrealizedPnl(),
                placed, filled, partial, byStatus.getOrDefault("CANCELLED", 0L), byStatus.getOrDefault("REJECTED", 0L),
                byStatus.getOrDefault("OPEN", 0L) + partial,
                percent(BigDecimal.valueOf(executedAtLeastPartly), BigDecimal.valueOf(placed)),
                trades, ((Number) t.get("buys")).longValue(), ((Number) t.get("sells")).longValue(),
                Money.normalize(new BigDecimal(t.get("turnover").toString())),
                percent(BigDecimal.valueOf(((Number) t.get("maker")).longValue()), BigDecimal.valueOf(trades)),
                ((Number) t.get("instruments")).longValue(),
                ranked.isEmpty() ? null : ranked.getLast().symbol(),
                ranked.isEmpty() ? null : ranked.getFirst().symbol(),
                standing == null ? null : standing.rank(), leaderboard.ranking().standings().size());
    }

    private static BigDecimal percent(BigDecimal part, BigDecimal whole) {
        return whole.signum() == 0 ? BigDecimal.ZERO.setScale(2)
                : part.multiply(HUNDRED).divide(whole, 2, RoundingMode.HALF_EVEN);
    }
}
