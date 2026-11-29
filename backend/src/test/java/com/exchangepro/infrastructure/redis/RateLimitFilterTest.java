package com.exchangepro.infrastructure.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** Which requests are limited, by what key, and what a rejection looks like. (The Lua script: RateLimiterIT.) */
class RateLimitFilterTest {

    private final RateLimiter limiter = mock(RateLimiter.class);
    private final RateLimitProperties props = new RateLimitProperties(true,
            new RateLimitProperties.Limit(20, 5), new RateLimitProperties.Limit(10, 0.1));
    private final RateLimitFilter filter =
            new RateLimitFilter(limiter, props, new ObjectMapper().findAndRegisterModules(), new SimpleMeterRegistry());

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    private static void signIn(String userId) {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "HS256").subject(userId).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @Test
    void orderPlacementIsLimitedPerUser() throws Exception {
        signIn("user-1");
        when(limiter.tryTake(any(), eq("user-1"))).thenReturn(new RateLimiter.Decision(true, 19, 0));
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(new MockHttpServletRequest("POST", "/api/v1/orders"), response, chain);

        assertThat(chain.getRequest()).isNotNull(); // passed on
        assertThat(response.getHeader("RateLimit-Limit")).isEqualTo("20");
        assertThat(response.getHeader("RateLimit-Remaining")).isEqualTo("19");
        verify(limiter).tryTake(props.ordersPolicy(), "user-1");
    }

    @Test
    void anEmptyBucketGets429WithRetryAfterAndAProblemBody() throws Exception {
        signIn("user-1");
        when(limiter.tryTake(any(), any())).thenReturn(new RateLimiter.Decision(false, 0, 1500));
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(new MockHttpServletRequest("DELETE", "/api/v1/orders/abc"), response, chain);

        assertThat(chain.getRequest()).isNull(); // NOT passed on
        assertThat(response.getStatus()).isEqualTo(429);
        assertThat(response.getHeader("Retry-After")).isEqualTo("2"); // 1.5 s rounded up
        assertThat(response.getContentAsString()).contains("\"code\":\"RATE_LIMITED\"");
    }

    @Test
    void loginIsLimitedPerClientIpAndForwardedHeadersAreNotTrusted() throws Exception {
        when(limiter.tryTake(any(), any())).thenReturn(new RateLimiter.Decision(true, 9, 0));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        request.setRemoteAddr("203.0.113.7");
        request.addHeader("X-Forwarded-For", "1.2.3.4");

        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        verify(limiter).tryTake(props.authPolicy(), "203.0.113.7");
    }

    @Test
    void readsAndOtherEndpointsAreNotLimited() throws Exception {
        signIn("user-1");
        filter.doFilter(new MockHttpServletRequest("GET", "/api/v1/orders"), new MockHttpServletResponse(),
                new MockFilterChain());
        filter.doFilter(new MockHttpServletRequest("POST", "/api/v1/auth/logout"), new MockHttpServletResponse(),
                new MockFilterChain());
        verify(limiter, never()).tryTake(any(), any());
    }

    @Test
    void tokenRefreshIsLimitedPerClientIpToo() throws Exception {
        when(limiter.tryTake(any(), any())).thenReturn(new RateLimiter.Decision(true, 9, 0));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/refresh");
        request.setRemoteAddr("198.51.100.4");

        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        verify(limiter).tryTake(props.authPolicy(), "198.51.100.4");
    }

    @Test
    void ifRedisIsDownRequestsAreAllowed() throws Exception {
        signIn("user-1");
        when(limiter.tryTake(any(), any())).thenThrow(new IllegalStateException("connection refused"));
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(new MockHttpServletRequest("POST", "/api/v1/orders"), response, chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(response.getStatus()).isEqualTo(200);
    }
}
