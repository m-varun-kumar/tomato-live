
package com.tomatolive.controller;

import com.tomatolive.dto.TrackingResponse;
import com.tomatolive.entity.Order;
import com.tomatolive.service.OrderService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import com.tomatolive.service.TrackingService;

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
    public Order createOrder(@RequestBody Order order) {
        return orderService.createOrder(order);
    }

    @GetMapping
    public List<Order> getAllOrders() {
        return orderService.getAllOrders();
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
            value = "/{orderId}/tracking/stream",
            produces = "text/event-stream"
    )
    public SseEmitter streamTracking(@PathVariable Long orderId) {
        return trackingService.subscribe(orderId);
    }


    @PutMapping("/{orderId}/delivered")
    public Order markOrderDelivered(@PathVariable Long orderId) {
        return orderService.markOrderDelivered(orderId);
    }

    @PutMapping("/{orderId}/picked-up")
    public Order markOrderPickedUp(@PathVariable Long orderId) {
        return orderService.markOrderPickedUp(orderId);
    }


}
