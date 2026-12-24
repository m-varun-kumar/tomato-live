
package com.tomatolive.service;

import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

@Service
public class DispatchEventProducer {

    private final KafkaTemplate<String, String> kafkaTemplate;

    public DispatchEventProducer(
            KafkaTemplate<String, String> kafkaTemplate) {
        this.kafkaTemplate = kafkaTemplate;
    }

    public void publishOrderReady(Long orderId) {
        kafkaTemplate.send(
                "order-ready",
                String.valueOf(orderId)
        );

        System.out.println(
                "Dispatch event sent for order: " + orderId
        );
    }
}
