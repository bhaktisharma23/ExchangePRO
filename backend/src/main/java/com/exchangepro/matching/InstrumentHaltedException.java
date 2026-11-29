package com.exchangepro.matching;

/** The instrument's book could not be rebuilt after a failure; it refuses commands until restart. */
public class InstrumentHaltedException extends RuntimeException {

    public InstrumentHaltedException(String symbol) {
        super("Trading in " + symbol + " is halted");
    }
}
