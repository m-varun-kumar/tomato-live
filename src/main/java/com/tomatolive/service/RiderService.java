
package com.tomatolive.service;

import com.tomatolive.entity.Order;
import com.tomatolive.entity.Rider;
import com.tomatolive.repository.OrderRepository;
import com.tomatolive.repository.RiderRepository;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class RiderService {

    private final RiderRepository riderRepository;
    private final OrderRepository orderRepository;
    private final TrackingService trackingService;

    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager entityManager;

    public RiderService(
            RiderRepository riderRepository,
            OrderRepository orderRepository,
            TrackingService trackingService) {

        this.riderRepository = riderRepository;
        this.orderRepository = orderRepository;
        this.trackingService = trackingService;
    }

    public Rider createRider(Rider rider) {
        rider.setId(null); // the database must choose the id
        if (rider.getCapacity() == null
                || rider.getCapacity() <= 0) {
            throw new IllegalArgumentException(
                    "Rider capacity must be greater than zero");
        }

        if (rider.getActiveOrders() == null) {
            rider.setActiveOrders(0);
        }

        if (rider.getActiveOrders() < 0
                || rider.getActiveOrders() > rider.getCapacity()) {
            throw new IllegalArgumentException(
                    "Active orders must be between zero and capacity");
        }

        if (rider.getAvailable() == null) {
            rider.setAvailable(true);
        }

        rider.setLastSeenAt(java.time.LocalDateTime.now());
        return riderRepository.save(rider);
    }

    public List<Rider> getAllRiders() {
        return riderRepository.findAll();
    }

    public Rider updateRiderLocation(
            Long riderId,
            Double latitude,
            Double longitude) {

        Rider rider = riderRepository.findById(riderId)
                .orElseThrow(() ->
                        new IllegalArgumentException("Rider not found"));

        if (latitude == null || !Double.isFinite(latitude)
                || latitude < -90 || latitude > 90) {
            throw new IllegalArgumentException("Invalid latitude");
        }

        if (longitude == null || !Double.isFinite(longitude)
                || longitude < -180 || longitude > 180) {
            throw new IllegalArgumentException("Invalid longitude");
        }

        rider.setLatitude(latitude);
        rider.setLongitude(longitude);
        rider.setLastSeenAt(java.time.LocalDateTime.now());

        riderRepository.updateLocation(
                riderId, latitude, longitude, rider.getLastSeenAt());
        Rider savedRider = rider;

        List<Order> assignedOrders =
                orderRepository.findByRider_Id(riderId);

        for (Order order : assignedOrders) {

            Map<String, Object> update = new HashMap<>();

            update.put("orderId", order.getId());
            update.put("orderStatus", order.getStatus().name());
            update.put("riderName", savedRider.getName());
            update.put("riderLatitude", savedRider.getLatitude());
            update.put("riderLongitude", savedRider.getLongitude());

            double distanceKm = calculateDistance(
                    order.getLatitude(),
                    order.getLongitude(),
                    savedRider.getLatitude(),
                    savedRider.getLongitude()
            );

            update.put(
                    "distanceKm",
                    Math.round(distanceKm * 100.0) / 100.0
            );

            int estimatedMinutes =
                    (int) Math.ceil(distanceKm / 20.0 * 60);

            update.put("estimatedMinutes", estimatedMinutes);

            trackingService.sendUpdate(order.getId(), update);
        }

        return savedRider;
    }

    // Existing method: finds the nearest eligible rider.
    public Rider findNearestAvailableRider(Order order) {
        return findNearestAvailableRider(order, new HashSet<>());
    }

    // New method: skips riders that have already failed selection.
    public Rider findNearestAvailableRider(
            Order order,
            Set<Long> excludedRiderIds) {

        List<Rider> riders = riderRepository.findByAvailableTrue();

        return riders.stream()
                .filter(rider ->
                        !excludedRiderIds.contains(rider.getId()))
                // Riders silent for 60 seconds are offline.
                .filter(rider ->
                        rider.getLastSeenAt() != null
                                && rider.getLastSeenAt().isAfter(
                                        java.time.LocalDateTime.now().minusSeconds(60)))
                .filter(rider ->
                        rider.getCapacity() != null
                                && rider.getActiveOrders() != null
                                && rider.getActiveOrders() < rider.getCapacity()
                                && rider.getLatitude() != null
                                && rider.getLongitude() != null
                                && calculateDistance(
                                        order.getLatitude(), order.getLongitude(),
                                        rider.getLatitude(), rider.getLongitude()) <= 10.0)
                .min(Comparator.comparingDouble(rider ->
                        calculateDistance(
                                order.getLatitude(),
                                order.getLongitude(),
                                rider.getLatitude(),
                                rider.getLongitude()
                        )))
                .orElseThrow(() ->
                        new IllegalStateException(
                                "No other eligible rider is available"));
    }

    private double calculateDistance(
            double orderLatitude,
            double orderLongitude,
            double riderLatitude,
            double riderLongitude) {

        double earthRadiusKm = 6371.0;

        double lat1 = Math.toRadians(orderLatitude);
        double lat2 = Math.toRadians(riderLatitude);

        double latDiff =
                Math.toRadians(riderLatitude - orderLatitude);

        double lonDiff =
                Math.toRadians(riderLongitude - orderLongitude);

        double a =
                Math.sin(latDiff / 2) * Math.sin(latDiff / 2)
                        + Math.cos(lat1) * Math.cos(lat2)
                        * Math.sin(lonDiff / 2) * Math.sin(lonDiff / 2);

        a = Math.max(0.0, Math.min(1.0, a));

        double c = 2 * Math.atan2(
                Math.sqrt(a),
                Math.sqrt(1.0 - a)
        );

        return earthRadiusKm * c;
    }

    public Rider saveRider(Rider rider) {
        return riderRepository.save(rider);
    }

    public Rider findRiderByIdForUpdate(Long riderId) {
        Rider rider = riderRepository.findByIdForUpdate(riderId)
                .orElseThrow(() ->
                        new IllegalArgumentException("Rider not found"));
        // Reload so a cached copy cannot hide another transaction's change.
        entityManager.refresh(rider, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        return rider;
    }

    public Rider recalculateActiveOrders(Long riderId) {

        Rider rider = riderRepository.findById(riderId)
                .orElseThrow(() ->
                        new IllegalArgumentException("Rider not found"));

        List<Order> assignedOrders =
                orderRepository.findByRider_Id(riderId);

        int activeCount = (int) assignedOrders.stream()
                .filter(order ->
                        order.getStatus() != com.tomatolive.entity.OrderStatus.DELIVERED
                                && order.getStatus() != com.tomatolive.entity.OrderStatus.CANCELLED)
                .count();

        rider.setActiveOrders(activeCount);

        rider.setAvailable(activeCount < rider.getCapacity());

        return riderRepository.save(rider);
    }

}
