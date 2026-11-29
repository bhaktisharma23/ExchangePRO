package com.exchangepro.matching;

/** The instrument's work queue is full; the caller should retry later (maps to HTTP 503 in Phase 5). */
public class MatchingEngineBusyException extends RuntimeException {

    public MatchingEngineBusyException(String symbol) {
        super("Matching engine for " + symbol + " is busy; please retry");
    }
}
