package com.exchangepro.infrastructure.redis;

import com.exchangepro.common.error.ApiProblems;
import com.exchangepro.common.error.ErrorCode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.filter.OncePerRequestFilter;

/** Refuses requests from a user an administrator has just disabled, even with a still-valid token. */
public class DisabledUserFilter extends OncePerRequestFilter {

    private final DisabledUsers disabledUsers;
    private final ObjectMapper json;

    public DisabledUserFilter(DisabledUsers disabledUsers, ObjectMapper json) {
        this.disabledUsers = disabledUsers;
        this.json = json;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof Jwt jwt && disabledUsers.isDisabled(jwt.getSubject())) {
            response.setStatus(ErrorCode.ACCOUNT_DISABLED.status().value());
            response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            json.writeValue(response.getOutputStream(),
                    ApiProblems.create(ErrorCode.ACCOUNT_DISABLED, "This account has been disabled"));
            return;
        }
        chain.doFilter(request, response);
    }
}
