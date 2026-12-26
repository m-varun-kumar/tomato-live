package com.tomatolive.repository;

import com.tomatolive.entity.Order;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface OrderRepository extends JpaRepository<Order, Long> {
    List<Order> findByRider_Id(Long riderId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Order o WHERE o.id = :id")
    Optional<Order> findByIdForUpdate(@Param("id") Long id);
    Optional<Order> findByIdempotencyKey(String idempotencyKey);

    List<Order> findByStatusAndRiderIsNull(com.tomatolive.entity.OrderStatus status);
}
