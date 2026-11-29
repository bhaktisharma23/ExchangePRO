package com.exchangepro.matching;

/** Why an order or cancel request was rejected. Stable codes, suitable for clients and events. */
public enum RejectReason {
    MISSING_FIELD,
    UNKNOWN_INSTRUMENT,
    INVALID_QUANTITY,
    QUANTITY_NOT_LOT_MULTIPLE,
    QUANTITY_TOO_LARGE,
    PRICE_REQUIRED,
    PRICE_NOT_ALLOWED,
    INVALID_PRICE,
    PRICE_NOT_ON_TICK,
    PRICE_TOO_HIGH,
    DUPLICATE_ORDER_ID,
    NO_LIQUIDITY,
    ORDER_NOT_FOUND,
    NOT_ORDER_OWNER,
    /** Set by the trading layer (Phase 5): a BUY needs more virtual cash than is available. */
    INSUFFICIENT_FUNDS,
    /** Set by the trading layer (Phase 5): a SELL needs more shares than are held and not already reserved. */
    INSUFFICIENT_SHARES
}
