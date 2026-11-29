package com.exchangepro.ledger;

public enum LedgerTransactionType {
    /** SYSTEM_FUNDING to the account's available cash, when an account is opened. */
    OPENING_BALANCE,
    /** Available to reserved, when a BUY order is placed. */
    ORDER_RESERVE,
    /** Reserved back to available, when a BUY order is cancelled or finishes with money left over. */
    ORDER_RELEASE,
    /** Buyer's reserved cash to seller's available cash (plus any price improvement back to the buyer). */
    TRADE_SETTLEMENT
}
