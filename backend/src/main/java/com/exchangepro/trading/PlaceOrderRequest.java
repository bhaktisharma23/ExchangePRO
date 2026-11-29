package com.exchangepro.trading;

import com.exchangepro.matching.OrderType;
import com.exchangepro.orderbook.Side;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/**
 * New order. Instrument rules (lot size, tick size, maximum quantity and price, price only for LIMIT) are
 * checked by the engine's validator and reported as {@code INVALID_ORDER} with a {@code reason}.
 *
 * @param limitPrice required for LIMIT, must be absent for MARKET. Send it as a string ("1500.05") to avoid
 *                   floating-point conversion in JavaScript clients.
 */
public record PlaceOrderRequest(
        @NotBlank @Size(max = 20) String symbol,
        @NotNull Side side,
        @NotNull OrderType type,
        @NotNull @Positive Long quantity,
        @DecimalMin(value = "0", inclusive = false) @Digits(integer = 15, fraction = 4) BigDecimal limitPrice) {}
