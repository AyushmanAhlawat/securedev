package com.securedev.backend.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/** Feature O2: every request checks its sign-in session first (see UserSessionService#validate). */
public class SessionValidationFilter extends OncePerRequestFilter {

    private final UserSessionService userSessionService;

    public SessionValidationFilter(UserSessionService userSessionService) {
        this.userSessionService = userSessionService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        userSessionService.validate(request);
        filterChain.doFilter(request, response);
    }
}
