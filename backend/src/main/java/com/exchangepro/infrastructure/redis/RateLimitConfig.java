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

    @Bean
    DisabledUserFilter disabledUserFilter(DisabledUsers disabledUsers, ObjectMapper objectMapper) {
        return new DisabledUserFilter(disabledUsers, objectMapper);
    }

    @Bean
    FilterRegistrationBean<DisabledUserFilter> disabledUserFilterRegistration(DisabledUserFilter filter) {
        FilterRegistrationBean<DisabledUserFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false); // runs inside the security chain only
        return registration;
    }

    /** Stops Spring Boot from ALSO registering the filter as a plain servlet filter. */
    @Bean
    FilterRegistrationBean<RateLimitFilter> rateLimitFilterRegistration(RateLimitFilter filter) {
        FilterRegistrationBean<RateLimitFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }
}
