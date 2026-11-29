package com.exchangepro.events;

/**
 * A message that can NEVER be processed, however often it is retried: invalid JSON, an unknown event type, or
 * a schema version this consumer does not understand. It is sent straight to the dead-letter topic without
 * retries, so it cannot block the messages behind it.
 */
public class PoisonEventException extends RuntimeException {

    public PoisonEventException(String message) {
        super(message);
    }

    public PoisonEventException(String message, Throwable cause) {
        super(message, cause);
    }
}
