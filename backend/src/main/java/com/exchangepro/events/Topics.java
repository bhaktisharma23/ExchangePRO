package com.exchangepro.events;

/**
 * Kafka topic names. A failed message that cannot be processed after retries goes to {@code <topic>.DLT}
 * (dead-letter topic), where it can be inspected and replayed instead of blocking the topic or being lost.
 *
 * <table>
 *   <caption>Topics</caption>
 *   <tr><th>Topic</th><th>Key</th><th>Why that key</th></tr>
 *   <tr><td>orders</td><td>account id</td><td>one account's order events stay in order</td></tr>
 *   <tr><td>trades</td><td>symbol</td><td>an instrument's trades stay in order</td></tr>
 *   <tr><td>balances</td><td>account id</td><td>the newest balance always arrives last</td></tr>
 *   <tr><td>market-prices</td><td>symbol</td><td>log-compacted: Kafka keeps the latest price per symbol</td></tr>
 * </table>
 */
public final class Topics {

    public static final String ORDERS = "exchangepro.orders";
    public static final String TRADES = "exchangepro.trades";
    public static final String BALANCES = "exchangepro.balances";
    public static final String MARKET_PRICES = "exchangepro.market-prices";
    public static final String DLT_SUFFIX = ".DLT";

    private Topics() {}

    public static String deadLetter(String topic) {
        return topic + DLT_SUFFIX;
    }
}
