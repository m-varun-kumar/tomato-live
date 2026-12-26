
package com.tomatolive.service;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;

@Service
public class DispatchWorker {

    private final RiderOfferService riderOfferService;

    public DispatchWorker(RiderOfferService riderOfferService) {
        this.riderOfferService = riderOfferService;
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

        riderOfferService.createOfferForOrder(orderId);
    }
}
