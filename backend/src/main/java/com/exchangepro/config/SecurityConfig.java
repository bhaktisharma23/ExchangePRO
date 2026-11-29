package com.exchangepro.config;

import com.exchangepro.auth.ProblemDetailsSecurityHandlers;
import com.exchangepro.infrastructure.redis.DisabledUserFilter;
import com.exchangepro.infrastructure.redis.RateLimitFilter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.security.web.header.writers.DelegatingRequestMatcherHeaderWriter;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.core.annotation.Order;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.beans.factory.annotation.Value;

/**
 * HTTP security rules.
 *
 * <ul>
 *   <li><b>Stateless</b>: no server-side HTTP session. Each request proves who it is with a JWT in the
 *       {@code Authorization: Bearer ...} header, verified by Spring's OAuth2 resource-server support.</li>
 *   <li><b>CSRF protection disabled</b>: CSRF abuses cookies that browsers attach automatically. Our API
 *       authenticates with a header that browsers never add on their own. The only cookie (refresh token) is
 *       {@code SameSite=Strict} and scoped to {@code /api/v1/auth}.</li>
 *   <li><b>Deny by default</b>: anything not explicitly public requires authentication.</li>
 * </ul>
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    /** BCrypt cost 12 (2^12 rounds, roughly 0.2-0.3 s per hash): slow enough to resist offline cracking. */
    static final int BCRYPT_STRENGTH = 12;

    @Bean
    SecurityFilterChain apiSecurityFilterChain(HttpSecurity http,
                                               JwtAuthenticationConverter jwtAuthenticationConverter,
                                               ProblemDetailsSecurityHandlers handlers,
                                               ObjectProvider<RateLimitFilter> rateLimitFilter,
                                               ObjectProvider<DisabledUserFilter> disabledUserFilter) throws Exception {
        http
                .headers(h -> h
                        // Spring defaults stay on: nosniff, X-Frame-Options DENY, no-cache on API responses,
                        // HSTS on HTTPS requests. Added:
                        .referrerPolicy(r -> r.policy(ReferrerPolicy.NO_REFERRER))
                        .addHeaderWriter(new StaticHeadersWriter("Permissions-Policy",
                                "camera=(), microphone=(), geolocation=(), payment=()"))
                        // API responses are JSON, never pages: forbid them from loading or embedding anything.
                        // (Not applied to Swagger UI, which needs its own scripts and styles.)
                        .addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(
                                new AntPathRequestMatcher("/api/**"),
                                new StaticHeadersWriter("Content-Security-Policy",
                                        "default-src 'none'; frame-ancestors 'none'"))))
                .csrf(AbstractHttpConfigurer::disable)
                .cors(Customizer.withDefaults())
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/login",
                                "/api/v1/auth/refresh", "/api/v1/auth/logout").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/system/status").permitAll()
                        .requestMatchers("/actuator/health/**", "/actuator/info").permitAll()
                        .requestMatchers("/actuator/metrics/**").hasRole("ADMIN")
                        .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        .requestMatchers("/error").permitAll()
                        // WebSocket handshake: browsers cannot send an Authorization header here, so the token is
                        // checked in the STOMP CONNECT frame instead (WebSocketAuthInterceptor).
                        .requestMatchers(HttpMethod.GET, "/ws", "/ws/**").permitAll()
                        .requestMatchers("/api/v1/admin/**").hasRole("ADMIN")
                        .anyRequest().authenticated())
                .oauth2ResourceServer(oauth -> oauth
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter))
                        .authenticationEntryPoint(handlers.authenticationEntryPoint())
                        .accessDeniedHandler(handlers.accessDeniedHandler()))
                .exceptionHandling(e -> e
                        .authenticationEntryPoint(handlers.authenticationEntryPoint())
                        .accessDeniedHandler(handlers.accessDeniedHandler()));
        // After the token check, so per-user limits know who the user is. (Absent in web-slice tests.)
        rateLimitFilter.ifAvailable(f -> http.addFilterAfter(f, BearerTokenAuthenticationFilter.class));
        disabledUserFilter.ifAvailable(f -> http.addFilterAfter(f, BearerTokenAuthenticationFilter.class));
        return http.build();
    }

    /**
     * Prometheus scraping: {@code /actuator/prometheus} with HTTP Basic (user {@code prometheus}, password from
     * {@code PROMETHEUS_SCRAPE_PASSWORD}). A separate chain, evaluated first, because the scraper has no user JWT.
     * Without a configured password the endpoint refuses everyone.
     */
    @Bean
    @Order(1)
    SecurityFilterChain prometheusSecurityFilterChain(HttpSecurity http, PasswordEncoder passwordEncoder,
                                                      @Value("${exchangepro.metrics.scrape-password:}") String password)
            throws Exception {
        http.securityMatcher("/actuator/prometheus")
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(Customizer.withDefaults())
                .userDetailsService(new InMemoryUserDetailsManager(User.withUsername("prometheus")
                        // A random password when none is configured: nobody can log in.
                        .password(passwordEncoder.encode(password.isBlank() ? java.util.UUID.randomUUID().toString() : password))
                        .roles("METRICS").build()))
                .authorizeHttpRequests(a -> a.anyRequest().hasRole("METRICS"));
        return http.build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(BCRYPT_STRENGTH);
    }
}
