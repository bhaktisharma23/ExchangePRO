package com.exchangepro.events;

/**
 * Every event the platform publishes, with its Kafka topic and current schema version.
 *
 * <h2>Versioning rules</h2>
 * <ul>
 *   <li>Adding an OPTIONAL field is backwards compatible: the version stays the same (consumers ignore unknown
 *       fields).</li>
 *   <li>Removing or renaming a field, or changing its meaning or type, is a breaking change: the version is
 *       increased. Consumers reject versions they do not understand (the message goes to the dead-letter topic
 *       instead of being misread).</li>
 * </ul>
 * The {@code wireName} is what appears in messages; it must never change for an existing event.
 */
public enum EventType {
    ORDER_PLACED("OrderPlaced", Topics.ORDERS, 1),
    ORDER_ACCEPTED("OrderAccepted", Topics.ORDERS, 1),
    ORDER_REJECTED("OrderRejected", Topics.ORDERS, 1),
    ORDER_PARTIALLY_FILLED("OrderPartiallyFilled", Topics.ORDERS, 1),
    ORDER_FILLED("OrderFilled", Topics.ORDERS, 1),
    ORDER_CANCELLED("OrderCancelled", Topics.ORDERS, 1),
    TRADE_EXECUTED("TradeExecuted", Topics.TRADES, 1),
    BALANCE_UPDATED("BalanceUpdated", Topics.BALANCES, 1),
    MARKET_PRICE_UPDATED("MarketPriceUpdated", Topics.MARKET_PRICES, 1);

    private final String wireName;
    private final String topic;
    private final int version;

    EventType(String wireName, String topic, int version) {
        this.wireName = wireName;
        this.topic = topic;
        this.version = version;
    }

    public String wireName() {
        return wireName;
    }

    public String topic() {
        return topic;
    }

    public int version() {
        return version;
    }

    public static EventType fromWireName(String name) {
        for (EventType t : values()) {
            if (t.wireName.equals(name)) {
                return t;
            }
        }
        throw new PoisonEventException("Unknown event type: " + name);
    }
}
