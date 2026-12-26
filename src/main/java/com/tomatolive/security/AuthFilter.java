package com.tomatolive.security;

import com.tomatolive.repository.OrderRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class AuthFilter extends OncePerRequestFilter {

    private static final Pattern ORDER = Pattern.compile("/api/orders/(\\d+)(/[a-z/-]+)?");
    private static final Pattern RIDER = Pattern.compile("/api/riders/(\\d+)/.+");

    private final JwtService jwt;
    private final OrderRepository orders;

    @Value("${auth.enabled:false}")
    private boolean enabled;

    public AuthFilter(JwtService jwt, OrderRepository orders) {
        this.jwt = jwt;
        this.orders = orders;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        if (!enabled || !path.startsWith("/api") || path.startsWith("/api/auth/")
                || path.equals("/api/payments/webhook")
                || path.equals("/api/eval/actors")) {
            chain.doFilter(request, response);
            return;
        }

        String header = request.getHeader("Authorization");
        JwtService.Principal user = header != null && header.startsWith("Bearer ")
                ? jwt.verify(header.substring(7)) : null;
        if (user == null) {
            reject(response, 401, "A valid Bearer token is required");
            return;
        }
        if (!allowed(user, request.getMethod(), path)) {
            reject(response, 403, "You are not allowed to do this");
            return;
        }
        request.setAttribute("user", user);
        chain.doFilter(request, response);
    }

    private boolean allowed(JwtService.Principal user, String method, String path) {
        if (user.role().equals("ADMIN")) {
            return true;
        }
        if (path.equals("/api/orders")) {
            return method.equals("POST") && user.role().equals("CUSTOMER");
        }
        if (path.equals("/api/support/ask")) {
            return user.role().equals("CUSTOMER");
        }
        Matcher rider = RIDER.matcher(path);
        if (rider.matches()) {
            return user.role().equals("RIDER") && user.id().equals(rider.group(1));
        }
        Matcher order = ORDER.matcher(path);
        if (!order.matches()) {
            return false;
        }
        Long orderId = Long.valueOf(order.group(1));
        String action = order.group(2) == null ? "" : order.group(2);

        if (method.equals("GET")) {
            return switch (user.role()) {
                case "CUSTOMER" -> ownsOrder(user, orderId);
                case "RIDER" -> carries(user, orderId);
                default -> user.role().equals("RESTAURANT");
            };
        }
        return switch (action) {
            case "/status" -> true; // checked again in the controller
            case "/preparing", "/ready" -> user.role().equals("RESTAURANT");
            case "/picked-up", "/delivered" ->
                    user.role().equals("RIDER") && carries(user, orderId);
            default -> false;
        };
    }

    private boolean ownsOrder(JwtService.Principal user, Long orderId) {
        return orders.findById(orderId)
                .map(o -> user.id().equals(o.getCustomerId()))
                .orElse(false);
    }

    private boolean carries(JwtService.Principal user, Long orderId) {
        return orders.findById(orderId)
                .map(o -> o.getRider() != null
                        && user.id().equals(String.valueOf(o.getRider().getId())))
                .orElse(false);
    }

    private void reject(HttpServletResponse response, int status, String message)
            throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.getWriter().write("{\"error\":\"" + message + "\"}");
    }
}
