
package com.tomatolive.controller;

import com.tomatolive.entity.Rider;
import com.tomatolive.service.RiderService;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/eval")
public class EvalController {

    private final RiderService riderService;

    @org.springframework.beans.factory.annotation.Value("${eval.enabled:false}")
    private boolean evalEnabled;

    @org.springframework.beans.factory.annotation.Autowired
    private com.tomatolive.security.JwtService jwt;

    public EvalController(RiderService riderService) {
        this.riderService = riderService;
    }

    @PostMapping("/actors")
    public Map<String, Object> createActors(
            @RequestBody Map<String, Object> request) {

        if (!evalEnabled) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.NOT_FOUND);
        }

        int riderCount = count(request, "riders");
        int restaurantCount = count(request, "restaurants");
        int customerCount = count(request, "customers");

        int capacity = request.get("rider_capacity") instanceof Number n
                ? n.intValue() : 2;

        if (riderCount < 0 || restaurantCount < 0 ||
                customerCount < 0 || capacity < 1) {
            throw new IllegalArgumentException(
                    "Actor counts must be non-negative and rider_capacity must be positive");
        }

        Map<?, ?> near = request.get("near") instanceof Map<?, ?> m
                ? m : Map.of();

        double lat = coordinate(near.get("lat"), 12.9716);
        double lng = coordinate(near.get("lng"), 77.5946);

        List<Map<String, Object>> riders = new ArrayList<>();
        List<Map<String, Object>> restaurants = new ArrayList<>();
        List<Map<String, Object>> customers = new ArrayList<>();

        for (int i = 0; i < riderCount; i++) {
            Rider rider = new Rider();
            rider.setName("Eval Rider " + UUID.randomUUID());
            rider.setLatitude(lat);
            rider.setLongitude(lng);
            rider.setAvailable(true);
            rider.setCapacity(capacity);
            rider.setActiveOrders(0);

            Rider saved = riderService.createRider(rider);

            riders.add(Map.of(
                    "id", saved.getId(),
                    "token", jwt.issue(String.valueOf(saved.getId()), "RIDER"),
                    "capacity", capacity
            ));
        }

        for (int i = 0; i < restaurantCount; i++) {
            String id = UUID.randomUUID().toString();
            restaurants.add(Map.of("id", id, "token", jwt.issue(id, "RESTAURANT")));
        }

        for (int i = 0; i < customerCount; i++) {
            String id = UUID.randomUUID().toString();
            customers.add(Map.of("id", id, "token", jwt.issue(id, "CUSTOMER")));
        }

        return Map.of(
                "riders", riders,
                "restaurants", restaurants,
                "customers", customers
        );
    }

    private int count(Map<String, Object> request, String key) {
        Object value = request.get(key);
        if (value == null) {
            return 0;
        }
        if (!(value instanceof Number n) || n.intValue() < 0) {
            throw new IllegalArgumentException(
                    key + " must be a non-negative number");
        }
        return n.intValue();
    }

    private double coordinate(Object value, double defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        if (!(value instanceof Number n)
                || !Double.isFinite(n.doubleValue())) {
            throw new IllegalArgumentException(
                    "Coordinates must be finite numbers");
        }
        return n.doubleValue();
    }
}
