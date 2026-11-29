package com.exchangepro.config;

import com.exchangepro.realtime.RealtimeProperties;
import com.exchangepro.realtime.WebSocketAuthInterceptor;
import com.exchangepro.realtime.WebSocketSessionRegistry;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;

/**
 * WebSocket endpoint ({@code /ws}) speaking STOMP, a small text protocol with CONNECT/SUBSCRIBE/MESSAGE frames.
 *
 * <ul>
 *   <li>Browsers may connect only from the configured origins (same list as CORS).</li>
 *   <li>Every connection must authenticate with an access token in its CONNECT frame; subscriptions are
 *       restricted and clients can never send ({@link WebSocketAuthInterceptor}).</li>
 *   <li>Private messages use Spring's user destinations: the server sends to {@code /user/{account}/queue/x}
 *       and only that account's own connections receive it.</li>
 *   <li>Heartbeats in both directions let both sides detect dead connections (laptop lid closed, Wi-Fi lost).</li>
 *   <li>Connections whose token expires are closed ({@link WebSocketSessionRegistry}); clients reconnect.</li>
 * </ul>
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private final ExchangeProProperties properties;
    private final RealtimeProperties realtime;
    private final WebSocketAuthInterceptor authInterceptor;
    private final WebSocketSessionRegistry sessionRegistry;

    public WebSocketConfig(ExchangeProProperties properties, RealtimeProperties realtime,
                           WebSocketAuthInterceptor authInterceptor, WebSocketSessionRegistry sessionRegistry) {
        this.properties = properties;
        this.realtime = realtime;
        this.authInterceptor = authInterceptor;
        this.sessionRegistry = sessionRegistry;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws").setAllowedOrigins(properties.cors().allowedOrigins().toArray(String[]::new));
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        ThreadPoolTaskScheduler heartbeatScheduler = new ThreadPoolTaskScheduler();
        heartbeatScheduler.setPoolSize(1);
        heartbeatScheduler.setThreadNamePrefix("ws-heartbeat-");
        heartbeatScheduler.initialize();
        long hb = realtime.heartbeat().toMillis();
        registry.enableSimpleBroker("/topic", "/queue")
                .setHeartbeatValue(new long[] {hb, hb})
                .setTaskScheduler(heartbeatScheduler);
        registry.setApplicationDestinationPrefixes("/app");
        registry.setUserDestinationPrefix("/user");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(authInterceptor);
    }

    @Override
    public void configureWebSocketTransport(WebSocketTransportRegistration registration) {
        registration.addDecoratorFactory(sessionRegistry)
                .setSendTimeLimit(10_000)                 // a client that cannot keep up is disconnected...
                .setSendBufferSizeLimit(512 * 1024);      // ...instead of buffering without limit
    }
}
