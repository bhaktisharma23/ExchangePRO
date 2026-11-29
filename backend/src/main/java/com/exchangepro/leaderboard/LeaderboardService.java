package com.exchangepro.leaderboard;

import com.exchangepro.common.money.Money;
import com.exchangepro.marketdata.LiveMarketState;
import com.exchangepro.marketdata.MarketDataService;
import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ranks traders by the return on their virtual starting capital, valued at the latest SIMULATED prices.
 *
 * <p><b>Privacy:</b> other users only ever see a display name, a rank, the percentage return and the number of
 * trades. Never cash, holdings, orders or absolute amounts. Only accounts that have traded at least once are
 * listed (registering alone does not put anyone on a public list); the simulated market maker and
 * administrators are never ranked.
 *
 * <p>Computed at most every {@link #REFRESH}; ranking every user on every request would not scale.
 */
@Service
public class LeaderboardService {

    static final Duration REFRESH = Duration.ofSeconds(30);
    public static final int TOP = 50;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final JdbcTemplate jdbc;
    private final LiveMarketState market;
    private final MarketDataService marketData;
    private final Clock clock;
    private volatile Ranking cached;

    public LeaderboardService(JdbcTemplate jdbc, LiveMarketState market, MarketDataService marketData, Clock clock) {
        this.jdbc = jdbc;
        this.market = market;
        this.marketData = marketData;
        this.clock = clock;
    }

    /** Internal per-account result (contains amounts: never sent to OTHER users). */
    public record Standing(UUID accountId, String displayName, BigDecimal startingCapital, BigDecimal equity,
                           BigDecimal returnAmount, BigDecimal returnPercent, long trades, int rank) {}

    public record Ranking(Instant asOf, List<Standing> standings, Map<UUID, Standing> byAccount) {}

    /** One public row. */
    public record Entry(int rank, String displayName,
                        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal returnPercent, long trades,
                        boolean you) {}

    public record LeaderboardResponse(Instant asOf, String priceSource, int rankedTraders, List<Entry> top,
                                      Entry you) {}

    @Transactional(readOnly = true)
    public LeaderboardResponse leaderboard(UUID viewerAccountId) {
        Ranking r = ranking();
        List<Entry> top = r.standings().stream().limit(TOP)
                .map(s -> entry(s, s.accountId().equals(viewerAccountId))).toList();
        Standing mine = viewerAccountId == null ? null : r.byAccount().get(viewerAccountId);
        return new LeaderboardResponse(r.asOf(), marketData.source().label(), r.standings().size(), top,
                mine == null ? null : entry(mine, true));
    }

    private static Entry entry(Standing s, boolean you) {
        return new Entry(s.rank(), s.displayName(), s.returnPercent(), s.trades(), you);
    }

    @Transactional(readOnly = true)
    public Ranking ranking() {
        Ranking current = cached;
        Instant now = Instant.now(clock);
        if (current != null && Duration.between(current.asOf(), now).compareTo(REFRESH) < 0) {
            return current;
        }
        Ranking fresh = compute(now);
        cached = fresh;
        return fresh;
    }

    /** Forces the next call to recompute (tests, and after admin changes in Phase 9). */
    public void invalidate() {
        cached = null;
    }

    private Ranking compute(Instant now) {
        record Row(UUID accountId, String name, BigDecimal cash, BigDecimal starting, long trades, Instant created) {}
        List<Row> rows = jdbc.query("""
                select a.id, u.display_name, a.available_balance + a.reserved_balance as cash, a.created_at,
                       coalesce((select sum(e.amount) from ledger_entries e
                                 join ledger_transactions t on t.id = e.transaction_id
                                 where e.account_id = a.id and t.type = 'OPENING_BALANCE'), 0) as starting,
                       (select count(*) from trades tr where tr.buy_account_id = a.id or tr.sell_account_id = a.id) as trades
                from accounts a join users u on u.id = a.user_id
                where a.kind = 'USER' and u.enabled
                """, (rs, i) -> new Row(rs.getObject(1, UUID.class), rs.getString(2), rs.getBigDecimal(3),
                rs.getBigDecimal(5), rs.getLong(6), rs.getTimestamp(4).toInstant()));

        Map<UUID, BigDecimal> holdingsValue = new HashMap<>();
        jdbc.query("""
                select p.account_id, p.symbol, p.quantity, p.cost_basis from positions p
                join accounts a on a.id = p.account_id where a.kind = 'USER' and p.quantity > 0
                """, rs -> {
            UUID account = rs.getObject(1, UUID.class);
            String symbol = rs.getString(2);
            long qty = rs.getLong(3);
            BigDecimal value = market.get(symbol)
                    .map(s -> s.quote().lastPrice().multiply(BigDecimal.valueOf(qty)))
                    .orElse(rs.getBigDecimal(4)); // no price yet: value at cost
            holdingsValue.merge(account, value, BigDecimal::add);
        });

        List<Standing> unranked = new ArrayList<>();
        for (Row row : rows) {
            if (row.trades() == 0 || row.starting().signum() <= 0) {
                continue;
            }
            BigDecimal equity = Money.normalize(row.cash().add(holdingsValue.getOrDefault(row.accountId(), BigDecimal.ZERO)));
            BigDecimal ret = Money.normalize(equity.subtract(row.starting()));
            BigDecimal pct = ret.multiply(HUNDRED).divide(row.starting(), 2, RoundingMode.HALF_EVEN);
            unranked.add(new Standing(row.accountId(), row.name(), Money.normalize(row.starting()), equity, ret, pct,
                    row.trades(), 0));
        }
        Map<UUID, Instant> created = new HashMap<>();
        rows.forEach(r -> created.put(r.accountId(), r.created()));
        unranked.sort(Comparator.comparing(Standing::returnPercent).reversed()
                .thenComparing(s -> created.get(s.accountId()))); // ties: the earlier trader ranks first

        List<Standing> ranked = new ArrayList<>(unranked.size());
        Map<UUID, Standing> byAccount = new HashMap<>();
        for (int i = 0; i < unranked.size(); i++) {
            Standing s = unranked.get(i);
            Standing withRank = new Standing(s.accountId(), s.displayName(), s.startingCapital(), s.equity(),
                    s.returnAmount(), s.returnPercent(), s.trades(), i + 1);
            ranked.add(withRank);
            byAccount.put(s.accountId(), withRank);
        }
        return new Ranking(now, List.copyOf(ranked), Map.copyOf(byAccount));
    }
}
