package com.tomato_live.backend.repositories;

import com.tomato_live.backend.models.DispatchStatus;
import com.tomato_live.backend.models.Order;
import com.tomato_live.backend.models.OrderStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderRepository extends JpaRepository<Order, UUID> {

    Optional<Order> findByCustomerIdAndIdempotencyKey(UUID customerId, String idempotencyKey);

    List<Order> findByCustomerId(UUID customerId);

    List<Order> findByRestaurantIdAndStatus(UUID restaurantId, OrderStatus status);

    List<Order> findByAssignedRiderIdAndStatus(UUID riderId, OrderStatus status);

    List<Order> findByDispatchStatus(DispatchStatus dispatchStatus);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Order o WHERE o.id = :id")
    Optional<Order> findByIdForUpdate(@Param("id") UUID id);

    @Query("""
            SELECT o FROM Order o
            JOIN FETCH o.customer
            JOIN FETCH o.restaurant
            LEFT JOIN FETCH o.assignedRider
            WHERE o.id = :id
            """)
    Optional<Order> findByIdWithTrackingDetails(@Param("id") UUID id);
}
