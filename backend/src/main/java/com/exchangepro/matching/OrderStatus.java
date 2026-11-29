package com.exchangepro.matching;

/**
 * Lifecycle of an order:
 * <pre>
 *   REJECTED                       (failed validation, or market order with no liquidity at all)
 *   OPEN ── fill ──► PARTIALLY_FILLED ── fill ──► FILLED
 *    │                     │
 *    └──── cancel ─────────┴──► CANCELLED   (user request, or the unfilled rest of a market order)
 * </pre>
 * FILLED, CANCELLED and REJECTED are final.
 */
public enum OrderStatus {
    OPEN,
    PARTIALLY_FILLED,
    FILLED,
    CANCELLED,
    REJECTED;

    public boolean isFinal() {
        return this == FILLED || this == CANCELLED || this == REJECTED;
    }
}
