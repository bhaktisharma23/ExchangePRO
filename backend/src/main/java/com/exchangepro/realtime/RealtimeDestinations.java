package com.exchangepro.realtime;

import java.util.Set;

/**
 * Every STOMP destination clients may subscribe to. Anything else is refused.
 *
 * <pre>
 *  public (any signed-in user)          private (only the owner's own connections)
 *  /topic/market/quotes                 /user/queue/orders    order status changes
 *  /topic/market/orderbook/{symbol}     /user/queue/trades    the user's own fills
 *  /topic/market/trades/{symbol}        /user/queue/balance   cash balance changes
 * </pre>
 *
 * A client subscribes to {@code /user/queue/orders}; Spring rewrites that to a queue unique to the session of
 * the authenticated user. Clients can therefore never name another user's queue, and direct subscriptions to
 * {@code /queue/...} are refused as well.
 */
public final class RealtimeDestinations {

    public static final String MARKET_PREFIX = "/topic/market/";
    public static final String ORDER_BOOK_PREFIX = "/topic/market/orderbook/";
    public static final String MARKET_TRADES_PREFIX = "/topic/market/trades/";

    public static final String USER_ORDERS = "/queue/orders";
    public static final String USER_TRADES = "/queue/trades";
    public static final String USER_BALANCE = "/queue/balance";

    static final Set<String> USER_QUEUES = Set.of("/user" + USER_ORDERS, "/user" + USER_TRADES, "/user" + USER_BALANCE);

    private RealtimeDestinations() {}

    public static String orderBook(String symbol) {
        return ORDER_BOOK_PREFIX + symbol;
    }

    public static String marketTrades(String symbol) {
        return MARKET_TRADES_PREFIX + symbol;
    }

    static boolean isAllowedSubscription(String destination) {
        return destination != null && (destination.startsWith(MARKET_PREFIX) || USER_QUEUES.contains(destination));
    }
}
