package com.exchangepro.matching;

public enum CancelReason {
    /** The owner asked to cancel a resting order. */
    USER_REQUESTED,
    /** A market order could only be partly filled; the rest is cancelled (market orders never rest). */
    INSUFFICIENT_LIQUIDITY
}
