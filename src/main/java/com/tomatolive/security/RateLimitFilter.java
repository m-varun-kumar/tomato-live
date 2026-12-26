package com.tomatolive.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

// Limits login, registration and AI support calls for each client address.
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private static final int LIMIT_PER_MINUTE = 10;

    private final Map<String, Integer> counts = new HashMap<>();
    private long currentMinute;

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        if (path.startsWith("/api/auth/") || path.startsWith("/api/support/")) {
            String forwarded = request.getHeader("X-Forwarded-For");
            String client = forwarded != null
                    ? forwarded.split(",")[0].trim()
                    : request.getRemoteAddr();
            if (!allow(client + " " + path)) {
                response.setStatus(429);
                response.setHeader("Retry-After", "60");
                response.setContentType("application/json");
                response.getWriter().write(
                        "{\"error\":\"Too many requests. Try again in a minute\"}");
                return;
            }
        }
        chain.doFilter(request, response);
    }

    // Fixed one-minute window. Kept in memory, so it is per instance.
    private synchronized boolean allow(String key) {
        long minute = System.currentTimeMillis() / 60_000;
        if (minute != currentMinute) {
            currentMinute = minute;
            counts.clear();
        }
        return counts.merge(key, 1, Integer::sum) <= LIMIT_PER_MINUTE;
    }
}
