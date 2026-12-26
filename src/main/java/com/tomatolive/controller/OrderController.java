
package com.tomatolive.controller;

import com.tomatolive.dto.TrackingResponse;
import com.tomatolive.entity.Order;
import com.tomatolive.service.OrderService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import com.tomatolive.service.TrackingService;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private final OrderService orderService;
    private final TrackingService trackingService;

    public OrderController(
            OrderService orderService,
            TrackingService trackingService) {

        this.orderService = orderService;
        this.trackingService = trackingService;
    }


    @PostMapping
    public Order createOrder(
            @RequestBody Order order,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestAttribute(name = "user", required = false)
            com.tomatolive.security.JwtService.Principal user) {
        boolean customer = user != null && user.role().equals("CUSTOMER");
        order.setCustomerId(customer ? user.id() : null);

        Order saved = orderService.createOrder(order, idempotencyKey);
        if (customer && !user.id().equals(saved.getCustomerId())) {
            throw new IllegalStateException("Idempotency-Key is already in use");
        }
        return saved;
    }
    @GetMapping
    public List<Order> getAllOrders() {
        return orderService.getAllOrders();
    }

    @GetMapping("/{orderId}")
    public Order getOrderById(@PathVariable Long orderId) {
        return orderService.getOrderById(orderId);
    }


    @PutMapping("/{orderId}/ready")
    public Order markOrderReady(@PathVariable Long orderId) {
        return orderService.markOrderReady(orderId);
    }

    @PutMapping("/{orderId}/preparing")
    public Order markOrderPreparing(@PathVariable Long orderId) {
        return orderService.markOrderPreparing(orderId);
    }

    @PutMapping("/{orderId}/assign")
    public Order assignRider(@PathVariable Long orderId) {
        return orderService.assignRider(orderId);
    }

    @GetMapping("/{orderId}/tracking")
    public TrackingResponse getTracking(@PathVariable Long orderId) {
        return orderService.getTracking(orderId);
    }
    @GetMapping(
            value = {"/{orderId}/track", "/{orderId}/tracking/stream"},
            produces = "text/event-stream"
    )
    public SseEmitter streamTracking(@PathVariable Long orderId) {
        Order order = orderService.getOrderById(orderId);
        SseEmitter emitter = trackingService.subscribe(orderId);

        // Send the current state immediately.
        trackingService.sendUpdate(orderId, order.getRider() == null
                ? Map.of("orderId", orderId,
                         "orderStatus", order.getStatus().name())
                : orderService.getTracking(orderId));
        return emitter;
    }


    @PutMapping("/{orderId}/delivered")
    public Order markOrderDelivered(@PathVariable Long orderId) {
        return orderService.markOrderDelivered(orderId);
    }

    @PutMapping("/{orderId}/picked-up")
    public Order markOrderPickedUp(@PathVariable Long orderId) {
        return orderService.markOrderPickedUp(orderId);
    }

    @PostMapping("/{orderId}/status")
    public Order updateOrderStatus(
            @PathVariable Long orderId,
            @RequestBody Map<String, String> request,
            @RequestAttribute(name = "user", required = false)
            com.tomatolive.security.JwtService.Principal user) {

        String status = request.get("status");

        if (status == null || status.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Status is required"
            );
        }

        if (user != null) {
            checkStatusRole(user, orderId, status.trim().toUpperCase());
        }
        return switch (status.trim().toUpperCase()) {
            case "ACCEPTED", "PREPARING" ->
                    orderService.markOrderPreparing(orderId);

            case "READY" ->
                    orderService.markOrderReady(orderId);

            case "PICKED_UP" ->
                    orderService.markOrderPickedUp(orderId);

            case "DELIVERED" ->
                    orderService.markOrderDelivered(orderId);

            case "CANCELLED" ->
                    orderService.cancelOrder(orderId);

            default -> throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Unsupported status: " + status
            );
        };
    }




    private void checkStatusRole(com.tomatolive.security.JwtService.Principal user,
                                 Long orderId, String status) {
        Order order = orderService.getOrderById(orderId);
        boolean allowed = switch (user.role()) {
            case "ADMIN" -> true;
            case "RESTAURANT" -> java.util.List.of(
                    "ACCEPTED", "PREPARING", "READY", "CANCELLED").contains(status);
            case "RIDER" -> (status.equals("PICKED_UP") || status.equals("DELIVERED"))
                    && order.getRider() != null
                    && user.id().equals(String.valueOf(order.getRider().getId()));
            case "CUSTOMER" -> status.equals("CANCELLED")
                    && user.id().equals(order.getCustomerId());
            default -> false;
        };
        if (!allowed) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "You are not allowed to do this");
        }
    }
}
