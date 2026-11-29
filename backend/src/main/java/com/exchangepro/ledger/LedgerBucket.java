package com.exchangepro.ledger;

/** Where a ledger entry's money sits. */
public enum LedgerBucket {
    /** A user's cash that can be spent on new BUY orders. */
    CASH_AVAILABLE,
    /** A user's cash locked by open BUY orders. Still theirs, but it cannot be spent twice. */
    CASH_RESERVED,
    /** The issuer of all virtual money (not a user). Its balance is minus the total money ever issued. */
    SYSTEM_FUNDING
}
