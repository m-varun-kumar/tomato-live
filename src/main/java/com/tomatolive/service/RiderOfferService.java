package com.tomatolive.service;

import com.tomatolive.entity.Order;
import com.tomatolive.entity.OrderStatus;
import com.tomatolive.entity.Rider;
import com.tomatolive.entity.RiderOffer;
import com.tomatolive.repository.OrderRepository;
import com.tomatolive.repository.RiderOfferRepository;
import jakarta.transaction.Transactional;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
public class RiderOfferService {

    private final RiderOfferRepository offerRepository;
    private final OrderRepository orderRepository;
    private final RiderService riderService;

    public RiderOfferService(
            RiderOfferRepository offerRepository,
            OrderRepository orderRepository,
            RiderService riderService) {
        this.offerRepository = offerRepository;
        this.orderRepository = orderRepository;
        this.riderService = riderService;
    }


    @Transactional
    public List<RiderOffer> getOffers(Long riderId) {

        LocalDateTime now = LocalDateTime.now();
        Set<Long> retryOrderIds = new HashSet<>();

        List<RiderOffer> pending =
                offerRepository.findByRider_IdAndStatus(
                        riderId, "PENDING");

        for (RiderOffer offer : pending) {
            if (!offer.getExpiresAt().isAfter(now)) {
                offer.setStatus("EXPIRED");
                offerRepository.save(offer);
                retryOrderIds.add(offer.getOrder().getId());
            }
        }


        List<RiderOffer> expired =
                offerRepository.findByStatus("EXPIRED");

        for (RiderOffer offer : expired) {
            retryOrderIds.add(offer.getOrder().getId());
        }

        // Attempt to offer each order to a different rider.
        for (Long orderId : retryOrderIds) {
            try {
                createOfferForOrder(orderId);
            } catch (IllegalStateException e) {
                System.out.println(
                        "Could not retry order " + orderId
                                + ": " + e.getMessage());
            }
        }

        return offerRepository.findByRider_IdAndStatus(
                riderId, "PENDING");
    }

    @Transactional
    public RiderOffer createOfferForOrder(Long orderId) {

        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() ->
                        new IllegalArgumentException("Order not found"));

//        if (order.getStatus() != OrderStatus.READY
//                || order.getRider() != null) {
//            throw new IllegalStateException(
//                    "Order is no longer available for offers");
//        }
        if (!"PAID".equals(order.getPaymentStatus())) {
            throw new IllegalStateException(
                    "Payment must succeed before creating a rider offer");
        }

        if (order.getStatus() != OrderStatus.READY
                || order.getRider() != null) {
            throw new IllegalStateException(
                    "Order is no longer available for offers");
        }

        List<RiderOffer> existing =
                offerRepository.findByOrder_Id(orderId);

        LocalDateTime now = LocalDateTime.now();
        Set<Long> excludedRiderIds = new HashSet<>();

        for (RiderOffer oldOffer : existing) {

            Long oldRiderId = oldOffer.getRider().getId();
            excludedRiderIds.add(oldRiderId);

            if ("PENDING".equals(oldOffer.getStatus())) {
                if (oldOffer.getExpiresAt().isAfter(now)) {
                    // Reuse an existing, unexpired offer.
                    return oldOffer;
                }

                oldOffer.setStatus("EXPIRED");
                offerRepository.save(oldOffer);
            }
        }

        Rider rider;

        try {
            rider = riderService.findNearestAvailableRider(
                    order, excludedRiderIds
            );
        } catch (IllegalStateException e) {
            // All eligible riders have already received an offer.
            // Allow another attempt with any eligible rider.
            rider = riderService.findNearestAvailableRider(
                    order, Set.of()
            );
        }
        RiderOffer offer = new RiderOffer();
        offer.setOrder(order);
        offer.setRider(rider);
        offer.setStatus("PENDING");
        offer.setCreatedAt(now);
        offer.setExpiresAt(now.plusSeconds(60));

        return offerRepository.save(offer);
    }

    @Transactional
    public RiderOffer acceptOffer(Long riderId, Long offerId) {

        RiderOffer offer = offerRepository.findById(offerId)
                .orElseThrow(() ->
                        new IllegalArgumentException("Offer not found"));

        if (!offer.getRider().getId().equals(riderId)) {
            throw new IllegalArgumentException(
                    "This offer does not belong to this rider");
        }

        if (!"PENDING".equals(offer.getStatus())) {
            throw new IllegalStateException(
                    "Offer is no longer pending");
        }

        if (!offer.getExpiresAt().isAfter(LocalDateTime.now())) {
            // Do not save and then throw in this transaction:
            // the exception could roll back the status update.
            throw new IllegalStateException("Offer has expired");
        }

        Order order = orderRepository.findByIdForUpdate(
                        offer.getOrder().getId())
                .orElseThrow(() ->
                        new IllegalArgumentException("Order not found"));

//        if (order.getStatus() != OrderStatus.READY
//                || order.getRider() != null) {
//            throw new IllegalStateException(
//                    "Order is no longer available");
//        }
        if (!"PAID".equals(order.getPaymentStatus())) {
            throw new IllegalStateException(
                    "Payment must succeed before accepting a rider offer");
        }

        if (order.getStatus() != OrderStatus.READY
                || order.getRider() != null) {
            throw new IllegalStateException(
                    "Order is no longer available");
        }

        Rider rider = riderService.findRiderByIdForUpdate(riderId);

        if (!Boolean.TRUE.equals(rider.getAvailable())
                || rider.getActiveOrders() == null
                || rider.getCapacity() == null
                || rider.getActiveOrders() >= rider.getCapacity()) {
            throw new IllegalStateException(
                    "Rider has no available capacity");
        }

        rider.setActiveOrders(rider.getActiveOrders() + 1);

        if (rider.getActiveOrders() >= rider.getCapacity()) {
            rider.setAvailable(false);
        }

        riderService.saveRider(rider);

        order.setRider(rider);
        order.setStatus(OrderStatus.ASSIGNED);
        orderRepository.save(order);

        offer.setStatus("ACCEPTED");

        return offerRepository.save(offer);
    }
}
