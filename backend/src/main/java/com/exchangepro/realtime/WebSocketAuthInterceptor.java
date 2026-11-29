package com.exchangepro.realtime;

import com.exchangepro.account.AccountService;
import com.exchangepro.user.UserCredentials;
import com.exchangepro.user.UserService;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.simp.user.SimpUser;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;

/**
 * Authentication and authorization for every frame a client sends over the WebSocket.
 *
 * <ul>
 *   <li><b>CONNECT</b> must carry {@code Authorization: Bearer <access token>} as a STOMP header (browsers cannot
 *       set headers on the WebSocket handshake itself). The token is verified exactly like for REST (signature,
 *       expiry, issuer); the user must exist and be enabled; at most N connections per user. Otherwise the
 *       connection is refused with a STOMP ERROR frame.</li>
 *   <li><b>SUBSCRIBE</b> only to the destinations in {@link RealtimeDestinations}, and only while the token is
 *       still valid.</li>
 *   <li><b>SEND</b> is never allowed: with a simple broker, a client message to {@code /topic/...} would be
 *       relayed to every subscriber (fake prices, fake fills).</li>
 * </ul>
 */
@Component
public class WebSocketAuthInterceptor implements ChannelInterceptor {

    private static final Logger log = LoggerFactory.getLogger(WebSocketAuthInterceptor.class);
    static final String EXPIRES_AT_ATTRIBUTE = "exchangepro.tokenExpiresAt";
    static final String USER_ID_ATTRIBUTE = "exchangepro.userId";

    private final JwtDecoder jwtDecoder;
    private final UserService users;
    private final AccountService accounts;
    private final SimpUserRegistry userRegistry;
    private final RealtimeProperties properties;
    private final MeterRegistry meters;
    private final Clock clock;

    public WebSocketAuthInterceptor(JwtDecoder jwtDecoder, UserService users, AccountService accounts,
                                    @org.springframework.context.annotation.Lazy SimpUserRegistry userRegistry,
                                    RealtimeProperties properties, MeterRegistry meters, Clock clock) {
        this.jwtDecoder = jwtDecoder;
        this.users = users;
        this.accounts = accounts;
        this.userRegistry = userRegistry;
        this.properties = properties;
        this.meters = meters;
        this.clock = clock;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || accessor.getCommand() == null) {
            return message;
        }
        switch (accessor.getCommand()) {
            case CONNECT -> authenticate(accessor);
            case SUBSCRIBE -> authorizeSubscription(accessor);
            case SEND -> throw refuse("send", "Clients may not send messages");
            default -> { }
        }
        return message;
    }

    private void authenticate(StompHeaderAccessor accessor) {
        String header = first(accessor.getNativeHeader("Authorization"));
        if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            throw refuse("connect", "Authentication required");
        }
        Jwt jwt;
        try {
            jwt = jwtDecoder.decode(header.substring(7).trim());
        } catch (JwtException ex) {
            throw refuse("connect", "Invalid or expired access token");
        }
        UUID userId;
        try {
            userId = UUID.fromString(jwt.getSubject());
        } catch (IllegalArgumentException ex) {
            throw refuse("connect", "Invalid access token");
        }
        UserCredentials user = users.findCredentialsById(userId).orElse(null);
        if (user == null || !user.enabled()) {
            throw refuse("connect", "Account unavailable");
        }
        UUID accountId = accounts.findAccountIdForUser(userId).orElse(null);
        String name = accountId != null ? accountId.toString() : "user:" + userId;

        SimpUser existing = userRegistry.getUser(name);
        if (existing != null && existing.getSessions().size() >= properties.maxSessionsPerUser()) {
            throw refuse("connect", "Too many open connections (at most " + properties.maxSessionsPerUser() + ")");
        }
        Instant expiresAt = jwt.getExpiresAt() != null ? jwt.getExpiresAt() : Instant.now(clock);
        accessor.setUser(new StompPrincipal(name, userId, user.role().name(), accountId, expiresAt));
        Map<String, Object> attributes = accessor.getSessionAttributes();
        if (attributes != null) {
            attributes.put(EXPIRES_AT_ATTRIBUTE, expiresAt);
            attributes.put(USER_ID_ATTRIBUTE, userId);
        }
        meters.counter("exchangepro.websocket.connects", "outcome", "accepted").increment();
    }

    private void authorizeSubscription(StompHeaderAccessor accessor) {
        if (!(accessor.getUser() instanceof StompPrincipal principal)) {
            throw refuse("subscribe", "Not authenticated");
        }
        if (!principal.expiresAt().isAfter(Instant.now(clock))) {
            throw refuse("subscribe", "Access token expired; reconnect with a new one");
        }
        String destination = accessor.getDestination();
        if (!RealtimeDestinations.isAllowedSubscription(destination)) {
            log.info("Refused WebSocket subscription of {} to {}", principal.getName(), destination);
            throw refuse("subscribe", "Subscription not allowed: " + destination);
        }
    }

    private MessageDeliveryException refuse(String stage, String reason) {
        meters.counter("exchangepro.websocket.refused", "stage", stage).increment();
        return new MessageDeliveryException(reason);
    }

    private static String first(List<String> values) {
        return values == null || values.isEmpty() ? null : values.getFirst();
    }
}
