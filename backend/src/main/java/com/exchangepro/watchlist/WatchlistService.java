package com.exchangepro.watchlist;

import com.exchangepro.common.error.ErrorCode;
import com.exchangepro.common.error.ExchangeProException;
import com.exchangepro.instrument.InstrumentService;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A user's list of instruments to keep an eye on. Small and simple, so plain SQL: adding an instrument that is
 * already there is a no-op (idempotent), and the list is capped at {@link #MAX_ITEMS}.
 */
@Service
public class WatchlistService {

    public static final int MAX_ITEMS = 50;

    private final JdbcTemplate jdbc;
    private final InstrumentService instruments;
    private final Clock clock;

    public WatchlistService(JdbcTemplate jdbc, InstrumentService instruments, Clock clock) {
        this.jdbc = jdbc;
        this.instruments = instruments;
        this.clock = clock;
    }

    public record WatchlistItem(String symbol, Instant addedAt) {}

    @Transactional(readOnly = true)
    public List<WatchlistItem> list(UUID userId) {
        return jdbc.query("select symbol, added_at from watchlist_items where user_id = ? order by added_at, symbol",
                (rs, i) -> new WatchlistItem(rs.getString(1), rs.getTimestamp(2).toInstant()), userId);
    }

    @Transactional
    public List<WatchlistItem> add(UUID userId, String symbol) {
        String s = instruments.getDefinition(symbol).symbol(); // 404 for unknown instruments
        // Serialise concurrent adds of the same user so the size check cannot be raced.
        jdbc.queryForList("select id from users where id = ? for update", userId);
        Integer count = jdbc.queryForObject("select count(*) from watchlist_items where user_id = ?", Integer.class,
                userId);
        boolean present = Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists(select 1 from watchlist_items where user_id = ? and symbol = ?)", Boolean.class,
                userId, s));
        if (!present) {
            if (count != null && count >= MAX_ITEMS) {
                throw new ExchangeProException(ErrorCode.BUSINESS_RULE_VIOLATION,
                        "A watchlist can hold at most " + MAX_ITEMS + " instruments");
            }
            jdbc.update("insert into watchlist_items (user_id, symbol, added_at) values (?, ?, ?)", userId, s,
                    Timestamp.from(Instant.now(clock)));
        }
        return list(userId);
    }

    @Transactional
    public List<WatchlistItem> remove(UUID userId, String symbol) {
        jdbc.update("delete from watchlist_items where user_id = ? and symbol = ?", userId,
                InstrumentService.normalizeSymbol(symbol));
        return list(userId);
    }
}
