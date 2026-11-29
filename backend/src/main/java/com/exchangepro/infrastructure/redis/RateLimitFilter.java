package com.exchangepro.infrastructure.redis;

import com.exchangepro.common.error.ApiProblems;
import com.exchangepro.common.error.ErrorCode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Applies rate limits (runs inside the security filter chain, after the access token has been checked).
 *
 * <ul>
 *   <li>{@code POST /api/v1/orders} and {@code DELETE /api/v1/orders/*}: per authenticated user.</li>
 *   <li>{@code POST /api/v1/auth/login} and {@code /register}: per client IP address.</li>
 * </ul>
 * Responses carry {@code RateLimit-Limit} and {@code RateLimit-Remaining}; a rejected request gets
 * {@code 429} with {@code Retry-After} (seconds) and a Problem Details body with code {@code RATE_LIMITED}.
 *
 * <p><b>If Redis is down, requests are allowed</b> (fail open) and the failure is logged and counted: losing
 * rate limiting for a while is better than stopping all trading. The client IP is the direct connection's
 * address; {@code X-Forwarded-For} is deliberately not trusted (a client could fake it).
 */
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);

    private final RateLimiter limiter;
    private final RateLimitProperties properties;
    private final ObjectMapper json;
    private final MeterRegistry meters;

    public RateLimitFilter(RateLimiter limiter, RateLimitProperties properties, ObjectMapper json,
                           MeterRegistry meters) {
        this.limiter = limiter;
        this.properties = properties;
        this.json = json;
        this.meters = meters;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        RateLimiter.Policy policy = null;
        String subject = null;
        String path = request.getRequestURI();
        String method = request.getMethod();
        if (path.startsWith("/api/v1/orders") && ("POST".equals(method) || "DELETE".equals(method))) {
            subject = currentUserId();
            policy = properties.ordersPolicy();
        } else if ("POST".equals(method) && (path.equals("/api/v1/auth/login")
                || path.equals("/api/v1/auth/register") || path.equals("/api/v1/auth/refresh"))) {
            subject = request.getRemoteAddr();
            policy = properties.authPolicy();
        }
        if (!properties.enabled() || policy == null || subject == null) {
            chain.doFilter(request, response);
            return;
        }

        RateLimiter.Decision decision;
        try {
            decision = limiter.tryTake(policy, subject);
        } catch (RuntimeException ex) {
            meters.counter("exchangepro.ratelimit.errors").increment();
            log.warn("Rate limiter unavailable, allowing request: {}", ex.getMessage());
            chain.doFilter(request, response);
            return;
        }
        response.setHeader("RateLimit-Limit", String.valueOf(policy.capacity()));
        response.setHeader("RateLimit-Remaining", String.valueOf(decision.remaining()));
        if (decision.allowed()) {
            chain.doFilter(request, response);
            return;
        }
        meters.counter("exchangepro.ratelimit.rejected", "policy", policy.name()).increment();
        long retryAfterSeconds = Math.max(1, (decision.retryAfterMillis() + 999) / 1000);
        response.setHeader("Retry-After", String.valueOf(retryAfterSeconds));
        response.setStatus(ErrorCode.RATE_LIMITED.status().value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        ProblemDetail problem = ApiProblems.create(ErrorCode.RATE_LIMITED,
                "Too many requests; retry after " + retryAfterSeconds + " second(s)");
        problem.setInstance(java.net.URI.create(path));
        json.writeValue(response.getOutputStream(), problem);
    }

    private static String currentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof Jwt jwt ? jwt.getSubject() : null;
    }
}
