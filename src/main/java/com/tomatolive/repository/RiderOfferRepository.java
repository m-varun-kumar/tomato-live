
package com.tomatolive.repository;

import com.tomatolive.entity.RiderOffer;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface RiderOfferRepository
        extends JpaRepository<RiderOffer, Long> {

    List<RiderOffer> findByRider_IdAndStatus(
            Long riderId, String status);
    List<RiderOffer> findByOrder_Id(Long orderId);
    List<RiderOffer> findByStatus(String status);
}
