package com.exchangepro.support;

import jakarta.websocket.ContainerProvider;
import jakarta.websocket.WebSocketContainer;
import java.lang.reflect.Type;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.springframework.messaging.converter.MappingJackson2MessageConverter;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

/** A STOMP-over-WebSocket client for integration tests, like the browser's: token in the CONNECT frame. */
public final class StompTestClient {

    public static final String ORIGIN = "http://localhost:5173";

    private StompTestClient() {}

    /** A connected session plus a future that completes if the server sends an ERROR frame or drops us. */
    public record Connection(StompSession session, CompletableFuture<String> closed) {

        @SuppressWarnings("unchecked")
        public BlockingQueue<Map<String, Object>> subscribe(String destination) {
            BlockingQueue<Map<String, Object>> received = new LinkedBlockingQueue<>();
            session.subscribe(destination, new StompFrameHandler() {
                @Override
                public Type getPayloadType(StompHeaders headers) {
                    return Map.class;
                }

                @Override
                public void handleFrame(StompHeaders headers, Object payload) {
                    received.add((Map<String, Object>) payload);
                }
            });
            return received;
        }

        public void disconnect() {
            if (session.isConnected()) {
                session.disconnect();
            }
        }
    }

    public static WebSocketStompClient client() {
        // Tomcat's Java WebSocket client defaults to an 8 KB text buffer; one quote batch for all instruments is
        // larger. (Browsers have no such limit.)
        WebSocketContainer container = ContainerProvider.getWebSocketContainer();
        container.setDefaultMaxTextMessageBufferSize(512 * 1024);
        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient(container));
        client.setInboundMessageSizeLimit(512 * 1024);
        MappingJackson2MessageConverter converter = new MappingJackson2MessageConverter();
        converter.getObjectMapper().findAndRegisterModules();
        client.setMessageConverter(converter);
        return client;
    }

    /** Connects with {@code accessToken} (null = no Authorization header). Throws if the server refuses. */
    public static Connection connect(int port, String accessToken) throws Exception {
        return connect(port, accessToken, ORIGIN);
    }

    public static Connection connect(int port, String accessToken, String origin) throws Exception {
        WebSocketHttpHeaders handshake = new WebSocketHttpHeaders();
        if (origin != null) {
            handshake.setOrigin(origin);
        }
        StompHeaders connect = new StompHeaders();
        if (accessToken != null) {
            connect.add("Authorization", "Bearer " + accessToken);
        }
        CompletableFuture<String> closed = new CompletableFuture<>();
        StompSession session = client().connectAsync("ws://localhost:" + port + "/ws", handshake, connect,
                new StompSessionHandlerAdapter() {
                    @Override
                    public void handleException(StompSession s, StompCommand command, StompHeaders headers,
                                                byte[] payload, Throwable exception) {
                        closed.complete("exception: " + exception.getMessage());
                    }

                    @Override
                    public void handleFrame(StompHeaders headers, Object payload) {
                        closed.complete("ERROR: " + headers.getFirst("message"));
                    }

                    @Override
                    public void handleTransportError(StompSession s, Throwable exception) {
                        closed.complete("transport: " + exception.getMessage());
                    }
                }).get(10, TimeUnit.SECONDS);
        return new Connection(session, closed);
    }
}
