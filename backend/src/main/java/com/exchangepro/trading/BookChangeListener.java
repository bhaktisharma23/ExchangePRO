package com.exchangepro.trading;

/**
 * Told, after a transaction COMMITTED, that an instrument's order book changed (an order was placed, filled or
 * cancelled). Implemented by the real-time module to push book updates. Called on the engine thread: must be
 * quick and must not throw.
 */
@FunctionalInterface
public interface BookChangeListener {

    void bookChanged(String symbol);
}
