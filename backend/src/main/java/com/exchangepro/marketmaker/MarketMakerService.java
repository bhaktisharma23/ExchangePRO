package com.exchangepro.marketmaker;

import com.exchangepro.account.Account;
import com.exchangepro.account.AccountService;
import com.exchangepro.audit.AuditAction;
import com.exchangepro.audit.AuditService;
import com.exchangepro.common.money.Money;
import com.exchangepro.instrument.InstrumentDefinition;
import com.exchangepro.instrument.InstrumentService;
import com.exchangepro.marketdata.LiveMarketState;
import com.exchangepro.marketdata.Quote;
import com.exchangepro.matching.InstrumentRules;
import com.exchangepro.matching.MatchingEngineService;
import com.exchangepro.matching.OrderType;
import com.exchangepro.orderbook.Side;
import com.exchangepro.portfolio.PositionService;
import com.exchangepro.trading.OrderResponse;
import com.exchangepro.trading.PlaceOrderRequest;
import com.exchangepro.trading.TradingService;
import com.exchangepro.user.UserService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * SIMULATED LIQUIDITY. A system account that keeps buy and sell quotes resting in every order book around the
 * simulated price, so users always have someone to trade with.
 *
 * <p>It is not special: it has its own cash and shares, places ordinary LIMIT orders through
 * {@link TradingService}, and is subject to the same validation, reservations, matching, settlement and ledger
 * as every user. Its shares are issued once, when it is created, and that issuance is audited.
 */
public class MarketMakerService {

    private static final Logger log = LoggerFactory.getLogger(MarketMakerService.class);
    static final String SYSTEM_EMAIL = "market-maker@system.exchangepro.invalid";
    private static final BigDecimal BPS = BigDecimal.valueOf(10_000);

    private final MarketMakerProperties properties;
    private final AccountService accounts;
    private final UserService users;
    private final PositionService positions;
    private final InstrumentService instruments;
    private final MatchingEngineService engine;
    private final TradingService trading;
    private final LiveMarketState market;
    private final AuditService audit;
    private final TransactionTemplate tx;

    private volatile Account account;

    public MarketMakerService(MarketMakerProperties properties, AccountService accounts, UserService users,
                              PositionService positions, InstrumentService instruments, MatchingEngineService engine,
                              TradingService trading, LiveMarketState market, AuditService audit,
                              PlatformTransactionManager transactionManager) {
        this.properties = properties;
        this.accounts = accounts;
        this.users = users;
        this.positions = positions;
        this.instruments = instruments;
        this.engine = engine;
        this.trading = trading;
        this.market = market;
        this.audit = audit;
        this.tx = new TransactionTemplate(transactionManager);
    }

    // ------------------------------------------------------------------ bootstrap

    /** Creates the market maker once (system user, account, cash, share inventory). Idempotent. */
    public Account bootstrap() {
        Account existing = accounts.findMarketMakerAccount().orElse(null);
        if (existing != null) {
            account = existing;
            return existing;
        }
        Account created = tx.execute(status -> {
            UUID userId = users.createSystemUser(SYSTEM_EMAIL, "Simulated Market Maker");
            Account mm = accounts.openMarketMakerAccount(userId, properties.cash());
            audit.record(AuditAction.MARKET_MAKER_CREATED, null, mm.getId(), "ACCOUNT", mm.getId(),
                    Map.of("cash", Money.normalize(properties.cash()).toPlainString(), "label", "SIMULATED LIQUIDITY"));
            for (InstrumentDefinition def : instruments.activeDefinitions()) {
                long qty = wholeLots(properties.inventoryValue(), def.referencePrice(), def.lotSize());
                positions.issueShares(mm.getId(), def.symbol(), qty, def.referencePrice());
                audit.record(AuditAction.SHARES_ISSUED, null, mm.getId(), "POSITION", null,
                        Map.of("symbol", def.symbol(), "quantity", qty,
                                "costPrice", def.referencePrice().toPlainString()));
            }
            return mm;
        });
        log.info("Created SIMULATED market maker account {} with {} INR and share inventory in every instrument",
                created.getId(), created.getAvailableBalance());
        account = created;
        return created;
    }

    // ------------------------------------------------------------------ quoting

    /** Refreshes quotes in every instrument. Failures in one instrument do not stop the others. */
    public void refreshAll() {
        if (account == null) {
            bootstrap();
        }
        for (String symbol : engine.symbols()) {
            try {
                refresh(symbol);
            } catch (RuntimeException ex) {
                log.warn("Market maker could not refresh quotes for {}: {}", symbol, ex.getMessage());
            }
        }
    }

    record Target(Side side, BigDecimal price, long quantity) {}

    /** Brings one instrument's quotes in line with the latest simulated bid/ask. */
    public void refresh(String symbol) {
        Quote quote = market.get(symbol).map(LiveMarketState.InstrumentSnapshot::quote).orElse(null);
        InstrumentRules rules = engine.rules(symbol);
        if (quote == null || rules == null || quote.bid() == null || quote.ask() == null) {
            return; // no price yet: nothing sensible to quote
        }
        if (!instruments.isTradingEnabled(symbol)) {
            return; // halted by an administrator: quotes stay as they are until trading resumes
        }
        List<Target> targets = targets(quote, rules);
        UUID accountId = account.getId();
        UUID actor = account.getUserId();

        // 1. Keep quotes close enough to a target; cancel the rest (first, so cancels free funds and shares).
        // A kept quote must also not cross the new quotes on the other side (that would trade with itself).
        BigDecimal lowestAsk = targets.stream().filter(t -> t.side() == Side.SELL).map(Target::price)
                .min(BigDecimal::compareTo).orElse(null);
        BigDecimal highestBid = targets.stream().filter(t -> t.side() == Side.BUY).map(Target::price)
                .max(BigDecimal::compareTo).orElse(null);
        List<Target> missing = new ArrayList<>(targets);
        for (OrderResponse open : trading.openOrders(accountId, symbol)) {
            boolean crossesNew = open.side() == Side.BUY
                    ? lowestAsk != null && open.limitPrice().compareTo(lowestAsk) >= 0
                    : highestBid != null && open.limitPrice().compareTo(highestBid) <= 0;
            Target match = crossesNew ? null : missing.stream()
                    .filter(t -> t.side() == open.side() && isClose(open.limitPrice(), t.price()))
                    .findFirst().orElse(null);
            if (match != null) {
                missing.remove(match);
            } else {
                trading.cancelForAccount(accountId, actor, open.orderId());
            }
        }

        // 2. Place what is missing, limited by the cash and shares actually available.
        BigDecimal cash = accounts.findById(accountId).map(Account::getAvailableBalance).orElse(BigDecimal.ZERO);
        long shares = positions.availableQuantity(accountId, symbol);
        for (Target t : missing) {
            long qty = t.quantity();
            if (t.side() == Side.SELL) {
                qty = Math.min(qty, shares - shares % rules.lotSize());
                shares -= Math.max(qty, 0);
            } else {
                long affordable = cash.divide(t.price(), 0, RoundingMode.DOWN).longValue();
                qty = Math.min(qty, affordable - affordable % rules.lotSize());
                cash = cash.subtract(t.price().multiply(BigDecimal.valueOf(Math.max(qty, 0))));
            }
            if (qty <= 0) {
                continue;
            }
            trading.placeForAccount(accountId, actor, "mm-" + UUID.randomUUID(),
                    new PlaceOrderRequest(symbol, t.side(), OrderType.LIMIT, qty, t.price()));
        }
    }

    /** Level i: bid x (1 - i x spacing) rounded DOWN to the tick; ask x (1 + i x spacing) rounded UP. */
    List<Target> targets(Quote quote, InstrumentRules rules) {
        List<Target> result = new ArrayList<>();
        for (int i = 0; i < properties.levels(); i++) {
            BigDecimal offset = BigDecimal.valueOf((long) i * properties.levelSpacingBps()).divide(BPS);
            BigDecimal bid = toTick(quote.bid().multiply(BigDecimal.ONE.subtract(offset)), rules.tickSize(),
                    RoundingMode.FLOOR);
            BigDecimal ask = toTick(quote.ask().multiply(BigDecimal.ONE.add(offset)), rules.tickSize(),
                    RoundingMode.CEILING);
            if (ask.compareTo(bid) <= 0) {
                ask = bid.add(rules.tickSize());
            }
            if (bid.signum() > 0) {
                result.add(new Target(Side.BUY, bid, wholeLots(properties.quoteValue(), bid, rules.lotSize())));
            }
            if (ask.compareTo(rules.maxPrice()) <= 0) {
                result.add(new Target(Side.SELL, ask, wholeLots(properties.quoteValue(), ask, rules.lotSize())));
            }
        }
        return result;
    }

    private boolean isClose(BigDecimal price, BigDecimal target) {
        BigDecimal distanceBps = price.subtract(target).abs().multiply(BPS).divide(target, 4, RoundingMode.HALF_EVEN);
        return distanceBps.compareTo(BigDecimal.valueOf(properties.requoteThresholdBps())) <= 0;
    }

    static BigDecimal toTick(BigDecimal price, BigDecimal tick, RoundingMode mode) {
        return Money.normalize(price.divide(tick, 0, mode).multiply(tick));
    }

    /** value / price, rounded down to whole lots, at least one lot. */
    static long wholeLots(BigDecimal value, BigDecimal price, int lotSize) {
        long shares = value.divide(price, 0, RoundingMode.DOWN).longValue();
        return Math.max(lotSize, shares - shares % lotSize);
    }

    public UUID accountId() {
        return account == null ? null : account.getId();
    }
}
