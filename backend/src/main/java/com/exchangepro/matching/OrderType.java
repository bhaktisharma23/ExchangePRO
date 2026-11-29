package com.exchangepro.matching;

public enum OrderType {
    /** Executes immediately against the best available prices; any unfilled remainder is cancelled. */
    MARKET,
    /** Executes at the limit price or better; any unfilled remainder rests in the book. */
    LIMIT
}
