package com.exchangepro.matching;

import com.exchangepro.instrument.InstrumentDefinition;
import java.math.BigDecimal;

/**
 * Trading rules the engine enforces for one instrument.
 *
 * @param maxOrderQuantity largest accepted order, a "fat finger" guard
 * @param maxPrice         highest accepted limit price, another fat-finger guard
 */
public record InstrumentRules(String symbol, BigDecimal tickSize, int lotSize, long maxOrderQuantity,
                              BigDecimal maxPrice) {

    public static InstrumentRules from(InstrumentDefinition def, long maxOrderQuantity, BigDecimal maxPrice) {
        return new InstrumentRules(def.symbol(), def.tickSize(), def.lotSize(), maxOrderQuantity, maxPrice);
    }
}
