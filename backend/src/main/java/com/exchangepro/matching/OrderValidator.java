package com.exchangepro.matching;

import java.math.BigDecimal;
import java.util.Optional;

/**
 * Validates an order against the instrument's rules before it can touch the book. Returns the FIRST problem
 * found, so a client gets one clear reason.
 *
 * <p>Public so the trading API can reject invalid input up front (HTTP 422) before reserving any funds; the
 * engine still re-validates everything itself.
 */
public final class OrderValidator {

    public record Violation(RejectReason reason, String message) {}

    private OrderValidator() {}

    public static Optional<Violation> validate(OrderRequest r, InstrumentRules rules) {
        if (r.orderId() == null || r.ownerId() == null || r.side() == null || r.type() == null
                || r.symbol() == null) {
            return violation(RejectReason.MISSING_FIELD, "orderId, ownerId, symbol, side and type are required");
        }
        if (!rules.symbol().equals(r.symbol())) {
            return violation(RejectReason.UNKNOWN_INSTRUMENT, "Unknown instrument " + r.symbol());
        }
        if (r.quantity() <= 0) {
            return violation(RejectReason.INVALID_QUANTITY, "Quantity must be positive");
        }
        if (r.quantity() % rules.lotSize() != 0) {
            return violation(RejectReason.QUANTITY_NOT_LOT_MULTIPLE,
                    "Quantity must be a multiple of the lot size " + rules.lotSize());
        }
        if (r.quantity() > rules.maxOrderQuantity()) {
            return violation(RejectReason.QUANTITY_TOO_LARGE,
                    "Quantity exceeds the maximum of " + rules.maxOrderQuantity());
        }
        BigDecimal price = r.limitPrice();
        if (r.type() == OrderType.MARKET) {
            return price == null ? Optional.empty()
                    : violation(RejectReason.PRICE_NOT_ALLOWED, "Market orders must not have a limit price");
        }
        if (price == null) {
            return violation(RejectReason.PRICE_REQUIRED, "Limit orders require a limit price");
        }
        if (price.signum() <= 0) {
            return violation(RejectReason.INVALID_PRICE, "Limit price must be positive");
        }
        if (price.remainder(rules.tickSize()).signum() != 0) {
            return violation(RejectReason.PRICE_NOT_ON_TICK,
                    "Limit price must be a multiple of the tick size " + rules.tickSize().stripTrailingZeros()
                            .toPlainString());
        }
        if (price.compareTo(rules.maxPrice()) > 0) {
            return violation(RejectReason.PRICE_TOO_HIGH, "Limit price exceeds the maximum of " + rules.maxPrice());
        }
        return Optional.empty();
    }

    private static Optional<Violation> violation(RejectReason reason, String message) {
        return Optional.of(new Violation(reason, message));
    }
}
