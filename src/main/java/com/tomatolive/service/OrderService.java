package com.tomatolive.service;

import com.tomatolive.entity.Order;
import com.tomatolive.entity.OrderStatus;
import com.tomatolive.entity.Rider;
import com.tomatolive.repository.OrderRepository;
import jakarta.transaction.Transactional;
import org.springframework.stereotype.Service;
import java.util.*;
import java.time.LocalDateTime;
import com.tomatolive.dto.TrackingResponse;

@Service
public class OrderService {
    private final OrderRepository orderRepository;
    private final RiderService riderService;
    private final DispatchEventProducer dispatchEventProducer;

    @org.springframework.beans.factory.annotation.Autowired
    private TrackingService trackingService;

    public OrderService(
            OrderRepository orderRepository,
            RiderService riderService,
            DispatchEventProducer dispatchEventProducer) {

        this.orderRepository = orderRepository;
        this.riderService = riderService;
        this.dispatchEventProducer = dispatchEventProducer;
    }


    public Order createOrder(Order order, String idempotencyKey) {

        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("Idempotency-Key header is required");
        }

        var existingOrder = orderRepository.findByIdempotencyKey(idempotencyKey);

        if (existingOrder.isPresent()) {
            return existingOrder.get();
        }

        if (order.getCustomerName() == null
                || order.getCustomerName().isBlank()) {
            throw new IllegalArgumentException("Customer name is required");
        }

        if (order.getLatitude() == null
                || !Double.isFinite(order.getLatitude())
                || order.getLatitude() < -90
                || order.getLatitude() > 90) {
            throw new IllegalArgumentException("Invalid latitude");
        }

        if (order.getLongitude() == null
                || !Double.isFinite(order.getLongitude())
                || order.getLongitude() < -180
                || order.getLongitude() > 180) {
            throw new IllegalArgumentException("Invalid longitude");
        }

        if (order.getTotal() == null
                || !Double.isFinite(order.getTotal())
                || order.getTotal() <= 0) {
            throw new IllegalArgumentException(
                    "Order total must be greater than zero");
        }

        // Never trust payment status or dispatch state supplied by the client.
        order.setId(null); // the database must choose the id
        order.setPaymentStatus("PENDING");
        order.setRider(null);
        order.setStatus(OrderStatus.PLACED);
        order.setCreatedAt(LocalDateTime.now());
        order.setIdempotencyKey(idempotencyKey);

        return orderRepository.save(order);
    }

    public List<Order> getAllOrders() {
        return orderRepository.findAll();
    }

    public Order getOrderById(Long orderId) {
        return orderRepository.findById(orderId)
                .orElseThrow(() ->
                        new IllegalArgumentException("Order not found"));
    }



    @Transactional
    public Order assignRider(Long orderId) {

        // Lock the order to prevent concurrent duplicate assignments.
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() ->
                        new IllegalArgumentException("Order not found"));
        if (!"PAID".equals(order.getPaymentStatus())) {
            throw new IllegalStateException(
                    "Payment must succeed before rider assignment");
        }

        // Kafka may deliver the same event more than once.
        if (order.getRider() != null) {
            return order;
        }

        if (order.getStatus() != OrderStatus.READY) {
            throw new IllegalStateException(
                    "Only READY orders can be assigned");
        }

        // Keep track of riders that could not accept this order.
        Set<Long> excludedRiderIds = new HashSet<>();

        while (true) {

            // Find the nearest rider, excluding failed candidates.
            Rider candidate = riderService.findNearestAvailableRider(
                    order, excludedRiderIds);

            // Lock the selected rider before changing capacity.
            Rider rider =
                    riderService.findRiderByIdForUpdate(candidate.getId());

            // Recheck capacity after obtaining the lock.
            if (!Boolean.TRUE.equals(rider.getAvailable())
                    || rider.getActiveOrders() == null
                    || rider.getCapacity() == null
                    || rider.getActiveOrders() >= rider.getCapacity()) {

                excludedRiderIds.add(rider.getId());
                continue;
            }

            // Reserve one slot for this order.
            rider.setActiveOrders(rider.getActiveOrders() + 1);

            if (rider.getActiveOrders() >= rider.getCapacity()) {
                rider.setAvailable(false);
            }

            riderService.saveRider(rider);

            order.setRider(rider);
            
            return orderRepository.save(order);
        }
    }

    @Transactional
    public Order markOrderReady(Long orderId) {
        Order order = lockOrder(orderId);

        if (order.getStatus() != OrderStatus.ACCEPTED
                && order.getStatus() != OrderStatus.PREPARING) {
            throw new IllegalStateException(
                    "Only ACCEPTED orders can be marked READY");
        }

        order.setStatus(OrderStatus.READY);
        Order saved = orderRepository.save(order);

        // Publish only after the database commit succeeds.
        org.springframework.transaction.support.TransactionSynchronizationManager
                .registerSynchronization(
                        new org.springframework.transaction.support.TransactionSynchronization() {
                            @Override
                            public void afterCommit() {
                                dispatchEventProducer.publishOrderReady(orderId);
                            }
                        });

        publishStatus(saved);
        return saved;
    }


    @Transactional
    public Order markOrderPreparing(Long orderId) {
        Order order = lockOrder(orderId);

        if (!"PAID".equals(order.getPaymentStatus())) {
            throw new IllegalStateException(
                    "Payment must succeed before the order is accepted");
        }
        if (order.getStatus() != OrderStatus.PLACED) {
            throw new IllegalStateException(
                    "Only PLACED orders can be ACCEPTED");
        }

        order.setStatus(OrderStatus.ACCEPTED);
        publishStatus(order);
        return orderRepository.save(order);
    }

    @Transactional
    public Order cancelOrder(Long orderId) {
        Order order = lockOrder(orderId);

        if (order.getStatus() == OrderStatus.PICKED_UP
                || order.getStatus() == OrderStatus.DELIVERED
                || order.getStatus() == OrderStatus.CANCELLED) {
            throw new IllegalStateException(
                    "Order can no longer be cancelled");
        }

        if (order.getRider() != null) {
            Rider rider = riderService.findRiderByIdForUpdate(
                    order.getRider().getId());
            rider.setActiveOrders(Math.max(0, rider.getActiveOrders() - 1));
            rider.setAvailable(rider.getActiveOrders() < rider.getCapacity());
            riderService.saveRider(rider);
        }

        order.setStatus(OrderStatus.CANCELLED);
        publishStatus(order);
        return orderRepository.save(order);
    }

    private Order lockOrder(Long orderId) {
        return orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() ->
                        new IllegalArgumentException("Order not found"));
    }

    private void publishStatus(Order order) {
        trackingService.sendUpdate(order.getId(), java.util.Map.of(
                "orderId", order.getId(),
                "orderStatus", order.getStatus().name()));
    }

    public TrackingResponse getTracking(Long orderId) {

        Order order = orderRepository.findById(orderId)
                .orElseThrow(() ->
                        new IllegalArgumentException("Order not found"));

        Rider rider = order.getRider();

        if (rider == null) {
            throw new IllegalStateException(
                    "No rider has been assigned to this order");
        }

        TrackingResponse response = new TrackingResponse();

        response.setOrderId(order.getId());
        response.setOrderStatus(order.getStatus().name());
        response.setRiderName(rider.getName());
        response.setRiderLatitude(rider.getLatitude());
        response.setRiderLongitude(rider.getLongitude());

        double distanceKm = calculateDistance(
                order.getLatitude(),
                order.getLongitude(),
                rider.getLatitude(),
                rider.getLongitude()
        );

        response.setDistanceKm(distanceKm);

// Assume an average speed of 20 km/h.
        int estimatedMinutes = (int) Math.ceil(distanceKm / 20.0 * 60);

        response.setEstimatedMinutes(estimatedMinutes);

        // Distance and ETA will be calculated in the next step.

        return response;
    }

    private double calculateDistance(
            double orderLatitude,
            double orderLongitude,
            double riderLatitude,
            double riderLongitude) {

        double earthRadiusKm = 6371.0;

        double lat1 = Math.toRadians(orderLatitude);
        double lat2 = Math.toRadians(riderLatitude);

        double latitudeDifference =
                Math.toRadians(riderLatitude - orderLatitude);

        double longitudeDifference =
                Math.toRadians(riderLongitude - orderLongitude);

        double a = Math.sin(latitudeDifference / 2)
                * Math.sin(latitudeDifference / 2)
                + Math.cos(lat1) * Math.cos(lat2)
                * Math.sin(longitudeDifference / 2)
                * Math.sin(longitudeDifference / 2);

        double c = 2 * Math.atan2(
                Math.sqrt(a),
                Math.sqrt(1 - a)
        );

        return earthRadiusKm * c;
    }


    @Transactional
    public Order markOrderDelivered(Long orderId) {

        // Lock the order so concurrent requests cannot deliver it twice.
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() ->
                        new IllegalArgumentException("Order not found"));

        // Repeated delivery requests must not decrement capacity twice.
        if (order.getStatus() == OrderStatus.DELIVERED) {
            return order;
        }

        if (order.getStatus() != OrderStatus.PICKED_UP) {
            throw new IllegalStateException(
                    "Only PICKED_UP orders can be delivered");
        }

        Rider assignedRider = order.getRider();

        if (assignedRider == null) {
            throw new IllegalStateException(
                    "No rider is assigned to this order");
        }

        // Lock the rider before updating capacity.
        Rider rider = riderService.findRiderByIdForUpdate(
                assignedRider.getId());

        if (rider.getActiveOrders() == null
                || rider.getActiveOrders() <= 0) {
            throw new IllegalStateException(
                    "Rider active-order count is invalid");
        }

        // Release one capacity slot.
        rider.setActiveOrders(rider.getActiveOrders() - 1);

        if (rider.getActiveOrders() < rider.getCapacity()) {
            rider.setAvailable(true);
        }

        riderService.saveRider(rider);

        order.setStatus(OrderStatus.DELIVERED);
        publishStatus(order);

        return orderRepository.save(order);
    }

    @Transactional
    public Order markOrderPickedUp(Long orderId) {

        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() ->
                        new IllegalArgumentException("Order not found"));

        if (order.getStatus() != OrderStatus.READY
                && order.getStatus() != OrderStatus.ASSIGNED) {
            throw new IllegalStateException(
                    "Only READY orders can be picked up");
        }

        if (order.getRider() == null) {
            throw new IllegalStateException(
                    "No rider is assigned to this order");
        }

        order.setStatus(OrderStatus.PICKED_UP);
        publishStatus(order);

        return orderRepository.save(order);
    }




}
