package com.exchangepro.realtime;

import java.security.Principal;
import java.time.Instant;
import java.util.UUID;

/**
 * Who a WebSocket connection belongs to, established from the access token in the STOMP CONNECT frame.
 *
 * <p>{@link #getName()} is what Spring uses to route {@code /user/queue/...} messages. It is the trading
 * ACCOUNT id, because every event carries the account id: pushing a private event needs no database lookup,
 * and it can only ever reach the connections of that account. Administrators have no account; their name
 * is {@code user:<id>} so no account event can match them.
 *
 * @param expiresAt when the access token expires; the connection is closed then (see WebSocketSessionRegistry)
 */
public record StompPrincipal(String name, UUID userId, String role, UUID accountId, Instant expiresAt)
        implements Principal {

    @Override
    public String getName() {
        return name;
    }
}
