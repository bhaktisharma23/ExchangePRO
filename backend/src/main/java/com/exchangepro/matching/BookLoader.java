package com.exchangepro.matching;

import java.util.List;

/**
 * Supplies the persisted state of an instrument's book. The in-memory book is only a fast copy of what the
 * database says is open, so it can always be rebuilt from here:
 * <ul>
 *   <li>at start-up (orders survive restarts), and</li>
 *   <li>after a command whose database transaction failed, to throw away in-memory changes that were never
 *       committed.</li>
 * </ul>
 */
@FunctionalInterface
public interface BookLoader {

    /**
     * @param orders       open orders, any order (the engine sorts them by sequence)
     * @param lastSequence the last sequence number the engine used for this instrument
     */
    record RestoredBook(List<RestingOrder> orders, long lastSequence) {
        public static final RestoredBook EMPTY = new RestoredBook(List.of(), 0);
    }

    BookLoader EMPTY = symbol -> RestoredBook.EMPTY;

    RestoredBook load(String symbol);
}
