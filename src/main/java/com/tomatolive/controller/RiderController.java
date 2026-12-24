
package com.tomatolive.controller;

import com.tomatolive.entity.Rider;
import com.tomatolive.service.RiderService;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/riders")
public class RiderController {

    private final RiderService riderService;

    public RiderController(RiderService riderService) {
        this.riderService = riderService;
    }

    @PostMapping
    public Rider createRider(@RequestBody Rider rider) {
        return riderService.createRider(rider);
    }

    @GetMapping
    public List<Rider> getAllRiders() {
        return riderService.getAllRiders();
    }

    @PutMapping("/{riderId}/location")
    public Rider updateRiderLocation(
            @PathVariable Long riderId,
            @RequestParam Double latitude,
            @RequestParam Double longitude) {

        return riderService.updateRiderLocation(
                riderId, latitude, longitude);
    }

    @PutMapping("/{riderId}/recalculate-active-orders")
    public Rider recalculateActiveOrders(@PathVariable Long riderId) {
        return riderService.recalculateActiveOrders(riderId);
    }

}
