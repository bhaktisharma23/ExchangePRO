package com.exchangepro.admin;

import com.exchangepro.common.web.PageResponse;
import com.exchangepro.infrastructure.outbox.OutboxPublisher;
import com.exchangepro.marketdata.LiveMarketState;
import com.exchangepro.matching.MatchingEngineService;
import com.exchangepro.realtime.WebSocketSessionRegistry;
import com.fasterxml.jackson.annotation.JsonFormat;
import java.lang.management.ManagementFactory;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.actuate.health.CompositeHealth;
import org.springframework.boot.actuate.health.HealthComponent;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-only views for administrators: every user's orders and trades (with who placed them), and the state of
 * the whole system. All SQL uses bind parameters; filters only ever add fixed SQL fragments.
 */
@Service
public class AdminMonitoringService {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private final JdbcTemplate jdbc;
    private final HealthEndpoint health;
    private final MatchingEngineService engine;
    private final OutboxPublisher outbox;
    private final WebSocketSessionRegistry webSockets;
    private final LiveMarketState market;
    private final Clock clock;

    public AdminMonitoringService(JdbcTemplate jdbc, HealthEndpoint health, MatchingEngineService engine,
                                  OutboxPublisher outbox, WebSocketSessionRegistry webSockets, LiveMarketState market,
                                  Clock clock) {
        this.jdbc = jdbc;
        this.health = health;
        this.engine = engine;
        this.outbox = outbox;
        this.webSockets = webSockets;
        this.market = market;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ orders

    public record AdminOrder(UUID orderId, String symbol, String side, String type, long quantity,
                             @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal limitPrice, String status,
                             long filledQuantity, long cancelledQuantity,
                             @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal reservedAmount,
                             String rejectReason, UUID accountId, String accountKind, String trader, String email,
                             Instant createdAt) {}

    @Transactional(readOnly = true)
    public PageResponse<AdminOrder> orders(String symbol, String status, String trader, int page, int size) {
        StringBuilder where = new StringBuilder(" where 1=1");
        List<Object> args = new ArrayList<>();
        if (symbol != null && !symbol.isBlank()) {
            where.append(" and o.symbol = ?");
            args.add(symbol.trim().toUpperCase());
        }
        if (status != null && !status.isBlank()) {
            where.append(" and o.status = ?");
            args.add(status.trim().toUpperCase());
        }
        if (trader != null && !trader.isBlank()) {
            where.append(" and (lower(u.email) like ? or lower(u.display_name) like ?)");
            String like = "%" + escapeLike(trader.trim().toLowerCase()) + "%";
            args.add(like);
            args.add(like);
        }
        String from = " from orders o join accounts a on a.id = o.account_id join users u on u.id = a.user_id";
        long total = jdbc.queryForObject("select count(*)" + from + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(size);
        pageArgs.add((long) page * size);
        List<AdminOrder> content = jdbc.query("""
                select o.id, o.symbol, o.side, o.type, o.quantity, o.limit_price, o.status, o.filled_quantity,
                       o.cancelled_quantity, o.reserved_amount, o.reject_reason, a.id, a.kind, u.display_name, u.email,
                       o.created_at""" + from + where + " order by o.created_at desc, o.id limit ? offset ?",
                (rs, i) -> new AdminOrder(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getLong(5), rs.getBigDecimal(6), rs.getString(7), rs.getLong(8), rs.getLong(9),
                        rs.getBigDecimal(10), rs.getString(11), rs.getObject(12, UUID.class), rs.getString(13),
                        rs.getString(14), rs.getString(15), instant(rs, 16)),
                pageArgs.toArray());
        return page(content, page, size, total);
    }

    // ------------------------------------------------------------------ trades

    public record AdminTrade(UUID tradeId, String symbol, @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal price,
                             long quantity, @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal value,
                             String takerSide, String buyer, String seller, UUID buyOrderId, UUID sellOrderId,
                             long engineSequence, Instant executedAt) {}

    @Transactional(readOnly = true)
    public PageResponse<AdminTrade> trades(String symbol, int page, int size) {
        String where = "";
        List<Object> args = new ArrayList<>();
        if (symbol != null && !symbol.isBlank()) {
            where = " where t.symbol = ?";
            args.add(symbol.trim().toUpperCase());
        }
        // (A plain string, not a text block: text blocks strip leading indentation, and the leading space matters.)
        String from = " from trades t"
                + " join accounts ba on ba.id = t.buy_account_id join users bu on bu.id = ba.user_id"
                + " join accounts sa on sa.id = t.sell_account_id join users su on su.id = sa.user_id";
        long total = jdbc.queryForObject("select count(*) from trades t" + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(size);
        pageArgs.add((long) page * size);
        List<AdminTrade> content = jdbc.query("""
                select t.id, t.symbol, t.price, t.quantity, t.price * t.quantity, t.taker_side, bu.display_name,
                       su.display_name, t.buy_order_id, t.sell_order_id, t.engine_sequence, t.executed_at""" + from
                        + where + " order by t.executed_at desc, t.id limit ? offset ?",
                (rs, i) -> new AdminTrade(rs.getObject(1, UUID.class), rs.getString(2), rs.getBigDecimal(3), rs.getLong(4),
                        rs.getBigDecimal(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getObject(9, UUID.class),
                        rs.getObject(10, UUID.class), rs.getLong(11), instant(rs, 12)),
                pageArgs.toArray());
        return page(content, page, size, total);
    }

    // ------------------------------------------------------------------ system

    public record SystemOverview(Instant asOf, String status, Map<String, String> components,
                                 Map<String, Object> trading, Map<String, Object> activity,
                                 Map<String, Object> runtime) {}

    @Transactional(readOnly = true)
    public SystemOverview overview() {
        Instant now = Instant.now(clock);
        HealthComponent h = health.health();
        Map<String, String> components = new LinkedHashMap<>();
        if (h instanceof CompositeHealth composite) {
            composite.getComponents().forEach((name, c) -> components.put(name, c.getStatus().getCode()));
        }

        Map<String, Object> trading = new LinkedHashMap<>();
        trading.put("engineRunning", engine.isRunning());
        trading.put("instruments", engine.symbols().size());
        trading.put("tradingHalted", jdbc.queryForList(
                "select symbol from instruments where active and not trading_enabled order by symbol", String.class));
        trading.put("openOrders", jdbc.queryForObject(
                "select count(*) from orders where status in ('OPEN','PARTIALLY_FILLED')", Long.class));
        trading.put("outboxPending", outbox.pendingCount());
        Instant oldest = outbox.oldestPending();
        trading.put("outboxOldestPendingSeconds", oldest == null ? 0 : Duration.between(oldest, now).toSeconds());
        trading.put("webSocketSessions", webSockets.openSessions());
        trading.put("pricesAsOf", market.asOf());

        Timestamp dayStart = Timestamp.from(LocalDate.now(clock.withZone(IST)).atStartOfDay(IST).toInstant());
        Map<String, Object> activity = new LinkedHashMap<>();
        activity.put("users", jdbc.queryForObject("select count(*) from users", Long.class));
        activity.put("disabledUsers", jdbc.queryForObject("select count(*) from users where not enabled", Long.class));
        activity.put("tradingAccounts", jdbc.queryForObject("select count(*) from accounts where kind = 'USER'", Long.class));
        activity.put("ordersToday", jdbc.queryForObject("select count(*) from orders where created_at >= ?", Long.class, dayStart));
        activity.put("tradesToday", jdbc.queryForObject("select count(*) from trades where executed_at >= ?", Long.class, dayStart));
        activity.put("turnoverToday", jdbc.queryForObject(
                "select coalesce(sum(price * quantity), 0) from trades where executed_at >= ?", BigDecimal.class, dayStart)
                .toPlainString());

        Runtime rt = Runtime.getRuntime();
        Map<String, Object> runtime = new LinkedHashMap<>();
        runtime.put("uptimeSeconds", ManagementFactory.getRuntimeMXBean().getUptime() / 1000);
        runtime.put("heapUsedMb", (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024));
        runtime.put("heapMaxMb", rt.maxMemory() / (1024 * 1024));
        runtime.put("threads", ManagementFactory.getThreadMXBean().getThreadCount());
        runtime.put("processors", rt.availableProcessors());
        runtime.put("javaVersion", System.getProperty("java.version"));

        return new SystemOverview(now, h.getStatus().getCode(), components, trading, activity, runtime);
    }

    // ------------------------------------------------------------------ helpers

    private static <T> PageResponse<T> page(List<T> content, int page, int size, long total) {
        return new PageResponse<>(content, page, size, total, (int) ((total + size - 1) / size));
    }

    private static Instant instant(ResultSet rs, int column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    static String escapeLike(String input) {
        return input.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
