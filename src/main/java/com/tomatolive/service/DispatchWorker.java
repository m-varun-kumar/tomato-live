
package com.tomatolive.service;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;

@Service
public class DispatchWorker {

    private final OrderService orderService;

    public DispatchWorker(OrderService orderService) {
        this.orderService = orderService;
    }

    @KafkaListener(
            topics = "order-ready",
            groupId = "dispatch-workers"
    )
    public void handleOrderReady(String message) {

        Long orderId = Long.parseLong(message);

        System.out.println(
                "Dispatch worker received order: " + orderId
        );

        try {
            orderService.assignRider(orderId);

            System.out.println(
                    "Rider assigned successfully for order: " + orderId
            );

        } catch (Exception exception) {
            System.err.println(
                    "Dispatch failed for order " + orderId
                            + ": " + exception.getMessage()
            );

            throw exception;
        }
    }
}
