
package com.tomatolive.controller;

import com.tomatolive.dto.RiderLocationRequest;
import com.tomatolive.entity.Rider;
import com.tomatolive.service.RiderOfferService;
import com.tomatolive.service.RiderService;
import org.springframework.web.bind.annotation.*;
import com.tomatolive.entity.RiderOffer;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/riders")
public class RiderController {
    private final RiderOfferService riderOfferService;

    private final RiderService riderService;


    public RiderController(
            RiderService riderService,
            RiderOfferService riderOfferService) {

        this.riderService = riderService;
        this.riderOfferService = riderOfferService;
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

    @PostMapping("/{riderId}/location")
    public Rider updateRiderLocationPost(
            @PathVariable Long riderId,
            @RequestBody RiderLocationRequest request) {

        return riderService.updateRiderLocation(
                riderId,
                request.getLatitude(),
                request.getLongitude()
        );
    }


    @PutMapping("/{riderId}/recalculate-active-orders")
    public Rider recalculateActiveOrders(@PathVariable Long riderId) {
        return riderService.recalculateActiveOrders(riderId);
    }


    @GetMapping("/{riderId}/offers")
    public Map<String, List<Map<String, Long>>> getOffers(
            @PathVariable Long riderId) {

        List<Map<String, Long>> offers =
                riderOfferService.getOffers(riderId)
                        .stream()
                        .map(offer -> Map.of(
                                "offer_id", offer.getId(),
                                "order_id", offer.getOrder().getId()
                        ))
                        .toList();

        return Map.of("offers", offers);
    }


    @PostMapping("/{riderId}/offers/{offerId}/accept")
    public RiderOffer acceptOffer(
            @PathVariable Long riderId,
            @PathVariable Long offerId) {
        return riderOfferService.acceptOffer(riderId, offerId);
    }


}
