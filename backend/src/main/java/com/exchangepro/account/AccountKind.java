package com.exchangepro.account;

public enum AccountKind {
    /** A registered person's virtual trading account. */
    USER,
    /**
     * The system liquidity provider (SIMULATED LIQUIDITY). Not a person: it cannot log in, and it trades under
     * exactly the same rules, reservations and ledger as users.
     */
    MARKET_MAKER
}
