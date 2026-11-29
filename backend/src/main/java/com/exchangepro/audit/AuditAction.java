package com.exchangepro.audit;

/** What happened. Stable names: they are stored in the audit log and must not be renamed. */
public enum AuditAction {
    ACCOUNT_OPENED,
    ORDER_PLACED,
    ORDER_REJECTED,
    ORDER_CANCELLED,
    MARKET_MAKER_CREATED,
    SHARES_ISSUED,
    USER_DISABLED,
    USER_ENABLED,
    TRADING_HALTED,
    TRADING_RESUMED
}
