package com.exchangepro.matching;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * An execution that an order WOULD produce against the current book (see {@link MatchingEngine#preview}).
 * Lets the trading layer know, before anything changes, which counterparties a trade will involve (to lock their
 * accounts in a fixed order) and what a market order will cost (to reserve exactly that amount).
 */
public record PreviewFill(UUID makerOrderId, UUID makerOwnerId, BigDecimal price, long quantity) {

    public BigDecimal notional() {
        return price.multiply(BigDecimal.valueOf(quantity));
    }
}
