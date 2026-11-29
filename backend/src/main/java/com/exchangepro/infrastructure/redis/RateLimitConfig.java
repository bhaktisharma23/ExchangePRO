package com.exchangepro.infrastructure.redis;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The rate-limit filter runs only inside the security chain (added by SecurityConfig), never twice. */
@Configuration
class RateLimitConfig {

    @Bean
    RateLimitFilter rateLimitFilter(RateLimiter limiter, RateLimitProperties properties, ObjectMapper objectMapper,
                                    MeterRegistry meters) {
        return new RateLimitFilter(limiter, properties, objectMapper, meters);
    }

    /** Stops Spring Boot from ALSO registering the filter as a plain servlet filter. */
    @Bean
    FilterRegistrationBean<RateLimitFilter> rateLimitFilterRegistration(RateLimitFilter filter) {
        FilterRegistrationBean<RateLimitFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }
}
