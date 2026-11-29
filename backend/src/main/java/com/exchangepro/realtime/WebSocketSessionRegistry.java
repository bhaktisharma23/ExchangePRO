package com.exchangepro.realtime;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;
import org.springframework.web.socket.handler.WebSocketHandlerDecoratorFactory;

/**
 * Tracks open WebSocket connections and closes those whose access token has expired.
 *
 * <p>A JWT is checked when the connection is opened, but a connection can stay open for hours. Without this,
 * a user whose 15-minute token expired (or who was disabled meanwhile) would keep receiving private pushes.
 * The client reacts to the close by reconnecting with a fresh token (it refreshes it first if needed).
 */
@Component
public class WebSocketSessionRegistry implements WebSocketHandlerDecoratorFactory, SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(WebSocketSessionRegistry.class);
    /** Custom close code (4000-4999 are reserved for applications): "token expired, reconnect". */
    public static final CloseStatus TOKEN_EXPIRED = new CloseStatus(4001, "Access token expired");
    public static final CloseStatus ACCOUNT_DISABLED = new CloseStatus(4003, "Account disabled");

    private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();
    private final Map<String, Instant> openedAt = new ConcurrentHashMap<>();
    private final RealtimeProperties properties;
    private final Clock clock;
    private volatile ScheduledExecutorService scheduler;

    public WebSocketSessionRegistry(RealtimeProperties properties, Clock clock, MeterRegistry meters) {
        this.properties = properties;
        this.clock = clock;
        Gauge.builder("exchangepro.websocket.sessions", sessions, Map::size)
                .description("Open WebSocket connections").register(meters);
    }

    @Override
    public WebSocketHandler decorate(WebSocketHandler handler) {
        return new WebSocketHandlerDecorator(handler) {
            @Override
            public void afterConnectionEstablished(WebSocketSession session) throws Exception {
                sessions.put(session.getId(), session);
                openedAt.put(session.getId(), Instant.now(clock));
                super.afterConnectionEstablished(session);
            }

            @Override
            public void afterConnectionClosed(WebSocketSession session, CloseStatus status) throws Exception {
                sessions.remove(session.getId());
                openedAt.remove(session.getId());
                super.afterConnectionClosed(session, status);
            }
        };
    }

    /** Closes every connection whose token has expired, or that never authenticated within one interval. */
    public int closeExpired() {
        Instant now = Instant.now(clock);
        int closed = 0;
        for (WebSocketSession session : sessions.values()) {
            Object expiresAt = session.getAttributes().get(WebSocketAuthInterceptor.EXPIRES_AT_ATTRIBUTE);
            Instant opened = openedAt.getOrDefault(session.getId(), now);
            boolean expired = expiresAt instanceof Instant at
                    ? !at.isAfter(now)
                    : opened.plus(properties.expiryCheckInterval()).isBefore(now); // never sent a valid CONNECT
            if (expired && session.isOpen()) {
                try {
                    session.close(TOKEN_EXPIRED);
                    closed++;
                } catch (IOException ex) {
                    log.debug("Could not close WebSocket session {}: {}", session.getId(), ex.getMessage());
                }
            }
        }
        return closed;
    }

    /** Closes every connection of one user (an administrator disabled the account). */
    public int closeSessionsOfUser(java.util.UUID userId) {
        int closed = 0;
        for (WebSocketSession session : sessions.values()) {
            if (userId.equals(session.getAttributes().get(WebSocketAuthInterceptor.USER_ID_ATTRIBUTE)) && session.isOpen()) {
                try {
                    session.close(ACCOUNT_DISABLED);
                    closed++;
                } catch (IOException ex) {
                    log.debug("Could not close WebSocket session {}: {}", session.getId(), ex.getMessage());
                }
            }
        }
        return closed;
    }

    public int openSessions() {
        return sessions.size();
    }

    @Override
    public synchronized void start() {
        if (scheduler != null) {
            return;
        }
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "ws-expiry");
            t.setDaemon(true);
            return t;
        });
        long every = properties.expiryCheckInterval().toMillis();
        scheduler.scheduleWithFixedDelay(() -> {
            try {
                int n = closeExpired();
                if (n > 0) {
                    log.info("Closed {} WebSocket connection(s) with an expired access token", n);
                }
            } catch (RuntimeException ex) {
                log.warn("WebSocket expiry check failed: {}", ex.getMessage());
            }
        }, every, every, TimeUnit.MILLISECONDS);
    }

    @Override
    public synchronized void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
    }

    @Override
    public boolean isRunning() {
        return scheduler != null;
    }
}
