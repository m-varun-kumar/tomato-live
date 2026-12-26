
package com.tomatolive.repository;

import com.tomatolive.entity.Rider;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface RiderRepository extends JpaRepository<Rider, Long> {
    List<Rider> findByAvailableTrue();
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM Rider r WHERE r.id = :id")
    Optional<Rider> findByIdForUpdate(@Param("id") Long id);

    // Writes only location columns, so a ping cannot overwrite the order count.
    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.transaction.annotation.Transactional
    @Query("UPDATE Rider r SET r.latitude = :latitude, r.longitude = :longitude, "
            + "r.lastSeenAt = :seenAt WHERE r.id = :id")
    void updateLocation(@Param("id") Long id,
                        @Param("latitude") Double latitude,
                        @Param("longitude") Double longitude,
                        @Param("seenAt") java.time.LocalDateTime seenAt);
}
