package com.tomatolive.service;

import com.tomatolive.entity.OrderStatus;
import com.tomatolive.repository.OrderRepository;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class OfferExpiryScheduler {

    private final OrderRepository orderRepository;
    private final RiderOfferService riderOfferService;

    public OfferExpiryScheduler(OrderRepository orderRepository,
                                RiderOfferService riderOfferService) {
        this.orderRepository = orderRepository;
        this.riderOfferService = riderOfferService;
    }

    // Every 5 seconds: move expired offers to the next rider.
    @Scheduled(fixedDelay = 5000)
    public void offerWaitingOrders() {
        for (var order : orderRepository.findByStatusAndRiderIsNull(OrderStatus.READY)) {
            try {
                riderOfferService.createOfferForOrder(order.getId());
            } catch (RuntimeException e) {
                System.out.println("Retry later for order "
                        + order.getId() + ": " + e.getMessage());
            }
        }
    }
}
