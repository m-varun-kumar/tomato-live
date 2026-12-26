
package com.tomatolive.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.entity.Order;
import com.tomatolive.entity.PaymentWebhookEvent;
import com.tomatolive.repository.OrderRepository;
import com.tomatolive.repository.PaymentWebhookEventRepository;
import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/payments")
public class PaymentWebhookController {

    private final OrderRepository orderRepository;
    private final PaymentWebhookEventRepository eventRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${payment.webhook.secret:}")
    private String webhookSecret;

    public PaymentWebhookController(
            OrderRepository orderRepository,
            PaymentWebhookEventRepository eventRepository) {

        this.orderRepository = orderRepository;
        this.eventRepository = eventRepository;
    }

    @PostMapping("/webhook")
    @Transactional
    public Map<String, Object> handleWebhook(
            @RequestHeader(value = "X-Signature", required = false)
            String signature,
            @RequestBody String rawBody) {

        // Temporary diagnostic: never print the secret itself.
        System.out.println("Payment webhook secret configured: "
                + (webhookSecret != null && !webhookSecret.isBlank()));

        if (webhookSecret == null || webhookSecret.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "Payment webhook secret is not configured");
        }

        verifySignature(signature, rawBody);

        try {
            JsonNode root = objectMapper.readTree(rawBody);
            JsonNode data = root.path("data");

            String eventId = root.path("id").asText("");
            String eventType = root.path("type").asText("");

            if (eventId.isBlank()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "Event id is required");
            }

            if (eventRepository.existsById(eventId)) {
                return Map.of(
                        "status", "already_processed",
                        "event_id", eventId);
            }

            if (!"payment.succeeded".equals(eventType)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Unsupported payment event type");
            }

            if (!data.path("order_id").canConvertToLong()
                    || !data.path("amount").isNumber()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Valid order_id and amount are required");
            }

            Long orderId = data.path("order_id").longValue();
            BigDecimal amount = data.path("amount").decimalValue();

            if (amount.signum() < 0) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Amount cannot be negative");
            }

            Order order = orderRepository.findById(orderId)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.NOT_FOUND, "Order not found"));

            if (order.getTotal() == null
                    || BigDecimal.valueOf(order.getTotal())
                    .compareTo(amount) != 0) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Payment amount does not match order total");
            }

            if ("PAID".equals(order.getPaymentStatus())) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Order is already paid by another event");
            }

            eventRepository.saveAndFlush(
                    new PaymentWebhookEvent(
                            eventId,
                            orderId,
                            LocalDateTime.now()));

            order.setPaymentStatus("PAID");
            orderRepository.save(order);

            Map<String, Object> response = new HashMap<>();
            response.put("status", "processed");
            response.put("event_id", eventId);
            response.put("order_id", orderId);
            response.put("payment_status", "PAID");

            return response;

        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid payment webhook payload");
        }
    }

    private void verifySignature(String header, String rawBody) {
        if (header == null || header.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Missing payment signature");
        }

        try {
            String timestamp = null;
            String suppliedSignature = null;

            for (String part : header.split(",")) {
                String[] pair = part.trim().split("=", 2);

                if (pair.length != 2) {
                    continue;
                }

                if ("t".equals(pair[0])) {
                    timestamp = pair[1];
                } else if ("v1".equals(pair[0])) {
                    suppliedSignature = pair[1];
                }
            }

            if (timestamp == null || suppliedSignature == null) {
                throw new IllegalArgumentException(
                        "Invalid signature format");
            }

            long timestampSeconds = Long.parseLong(timestamp);

            if (Math.abs(
                    Instant.now().getEpochSecond() - timestampSeconds
            ) > 300) {
                throw new IllegalArgumentException(
                        "Expired signature timestamp");
            }

            String signedPayload = timestamp + "." + rawBody;

            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(
                    webhookSecret.getBytes(StandardCharsets.UTF_8),
                    "HmacSHA256"));

            byte[] expected = mac.doFinal(
                    signedPayload.getBytes(StandardCharsets.UTF_8));

            byte[] supplied = java.util.HexFormat.of()
                    .parseHex(suppliedSignature);

            if (!MessageDigest.isEqual(expected, supplied)) {
                throw new IllegalArgumentException(
                        "Signature does not match");
            }

        } catch (Exception ex) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Invalid payment signature");
        }
    }
}
