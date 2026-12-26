package com.tomatolive.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.entity.Order;
import com.tomatolive.entity.OrderStatus;
import com.tomatolive.service.OrderService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;

@RestController
@RequestMapping("/api/support")
public class SupportController {

    private static final String TOOL = "get_order_status";

    private final OrderService orderService;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5)).build();

    @Value("${groq.api.key:}")
    private String apiKey;

    @Value("${groq.model:openai/gpt-oss-120b}")
    private String model;

    public SupportController(OrderService orderService) {
        this.orderService = orderService;
    }

    @PostMapping("/ask")
    public Map<String, Object> ask(
            @RequestBody Map<String, Object> request,
            @RequestAttribute(name = "user", required = false)
            com.tomatolive.security.JwtService.Principal user) {
        if (!(request.get("order_id") instanceof Number id)
                || !(request.get("question") instanceof String question)
                || question.isBlank() || question.length() > 500) {
            throw new IllegalArgumentException(
                    "order_id and a question of up to 500 characters are required");
        }

        if (user != null && user.role().equals("CUSTOMER") && !user.id()
                .equals(orderService.getOrderById(id.longValue()).getCustomerId())) {
            throw new IllegalArgumentException("Order not found");
        }

        // Real data from the database. The model never supplies the status.
        Map<String, Object> facts = facts(id.longValue());

        String answer = null;
        if (!apiKey.isBlank()) {
            try {
                answer = askModel(question, facts);
            } catch (Exception e) {
                System.out.println("AI support failed: " + e.getMessage());
            }
        }

        Map<String, Object> response = new LinkedHashMap<>(facts);
        response.put("source", answer == null ? "fallback" : "ai");
        response.put("answer", answer != null ? answer
                : "Your order " + id.longValue() + " is " + facts.get("status")
                + ". " + facts.get("delay_explanation"));
        return response;
    }

    private Map<String, Object> facts(Long orderId) {
        Order order = orderService.getOrderById(orderId);
        OrderStatus status = order.getStatus();

        String reason;
        String explanation;
        if (status == OrderStatus.CANCELLED) {
            reason = "CANCELLED";
            explanation = "The order was cancelled.";
        } else if (status == OrderStatus.DELIVERED) {
            reason = "NONE";
            explanation = "The order has been delivered.";
        } else if (!"PAID".equals(order.getPaymentStatus())) {
            reason = "PAYMENT_PENDING";
            explanation = "Payment has not been confirmed yet.";
        } else if (status == OrderStatus.PICKED_UP) {
            reason = "RIDER_EN_ROUTE";
            explanation = "The rider has picked up the food and is on the way.";
        } else if (status == OrderStatus.READY && order.getRider() == null) {
            reason = "WAITING_FOR_RIDER";
            explanation = "The food is ready and we are waiting for a rider to accept.";
        } else if (order.getRider() != null) {
            reason = "WAITING_FOR_PICKUP";
            explanation = "A rider is assigned but has not picked up the food yet.";
        } else {
            reason = "RESTAURANT_PREPARING";
            explanation = "The restaurant has not marked the food ready yet.";
        }

        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("order_id", order.getId());
        facts.put("status", status.name());
        facts.put("delay_reason", reason);
        facts.put("delay_explanation", explanation);
        if (order.getCreatedAt() != null) {
            facts.put("minutes_since_order", Duration.between(
                    order.getCreatedAt(), LocalDateTime.now()).toMinutes());
        }
        if (order.getRider() != null && status != OrderStatus.DELIVERED
                && status != OrderStatus.CANCELLED) {
            var tracking = orderService.getTracking(orderId);
            facts.put("rider_distance_km", tracking.getDistanceKm());
            facts.put("rider_eta_minutes", tracking.getEstimatedMinutes());
        }
        return facts;
    }

    private String askModel(String question, Map<String, Object> facts)
            throws Exception {
        List<Object> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content",
                "You are a food delivery support agent. Call " + TOOL
                + " and answer only from its result, in at most three sentences. "
                + "Never invent a status, time or reason. "
                + "If the result does not say, say you do not know."));
        messages.add(Map.of("role", "user", "content", question));

        // Step 1: the model calls the tool.
        JsonNode first = call(messages, Map.of("type", "function",
                "function", Map.of("name", TOOL)));
        JsonNode toolCall = first.path("tool_calls").path(0);
        if (toolCall.isMissingNode()) {
            return null;
        }

        // Step 2: return real data for the requested order only.
        messages.add(Map.of("role", "assistant",
                "tool_calls", first.path("tool_calls")));
        for (JsonNode c : first.path("tool_calls")) {
            messages.add(Map.of("role", "tool",
                    "tool_call_id", c.path("id").asText(),
                    "content", mapper.writeValueAsString(facts)));
        }

        String text = call(messages, "none").path("content").asText("");
        return text.isBlank() ? null : text;
    }

    private JsonNode call(List<Object> messages, Object toolChoice)
            throws Exception {
        Map<String, Object> tool = Map.of("type", "function", "function", Map.of(
                "name", TOOL,
                "description", "Get the real status of the customer's order",
                "parameters", Map.of("type", "object", "properties", Map.of())));

        String body = mapper.writeValueAsString(Map.of(
                "model", model,
                "messages", messages,
                "tools", List.of(tool),
                "tool_choice", toolChoice,
                "temperature", 0));

        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("https://api.groq.com/openai/v1/chat/completions"))
                .timeout(Duration.ofSeconds(15))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();

        HttpResponse<String> response =
                http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IllegalStateException("Groq returned "
                    + response.statusCode() + ": " + response.body());
        }
        return mapper.readTree(response.body())
                .path("choices").path(0).path("message");
    }
}
