package com.exchangepro.common.error;

import org.springframework.http.HttpStatus;

/**
 * Stable, machine-readable error codes returned in every error response ({@code code} property).
 * Clients should branch on the code, never on the human-readable message.
 */
public enum ErrorCode {
    VALIDATION_FAILED(HttpStatus.BAD_REQUEST),
    MALFORMED_REQUEST(HttpStatus.BAD_REQUEST),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED),
    INVALID_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED),
    FORBIDDEN(HttpStatus.FORBIDDEN),
    ACCOUNT_DISABLED(HttpStatus.FORBIDDEN),
    RESOURCE_NOT_FOUND(HttpStatus.NOT_FOUND),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED),
    CONFLICT(HttpStatus.CONFLICT),
    EMAIL_ALREADY_REGISTERED(HttpStatus.CONFLICT),
    BUSINESS_RULE_VIOLATION(HttpStatus.UNPROCESSABLE_ENTITY),
    /** The order breaks an instrument rule (tick, lot, limits...). The {@code reason} property says which. */
    INVALID_ORDER(HttpStatus.UNPROCESSABLE_ENTITY),
    /** The Idempotency-Key was already used for a DIFFERENT request. */
    IDEMPOTENCY_KEY_REUSED(HttpStatus.UNPROCESSABLE_ENTITY),
    /** The order is already filled or rejected. */
    ORDER_NOT_CANCELLABLE(HttpStatus.CONFLICT),
    /** An administrator has halted trading in this instrument; cancellations still work. */
    TRADING_HALTED(HttpStatus.CONFLICT),
    /** Too many requests; see the Retry-After header. */
    RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS),
    MARKET_DATA_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
    /** The instrument's matching queue is full; retry with the same Idempotency-Key. */
    TRADING_BUSY(HttpStatus.SERVICE_UNAVAILABLE),
    /** Trading is temporarily unavailable (engine stopped, instrument halted, or processing timed out). */
    TRADING_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR);

    private final HttpStatus status;

    ErrorCode(HttpStatus status) {
        this.status = status;
    }

    public HttpStatus status() {
        return status;
    }
}
