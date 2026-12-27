package com.tomato_live.backend.repositories;

import com.tomato_live.backend.models.DispatchOffer;
import com.tomato_live.backend.models.OfferStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DispatchOfferRepository extends JpaRepository<DispatchOffer, UUID> {

    List<DispatchOffer> findByOrderId(UUID orderId);

    List<DispatchOffer> findByOrderIdAndStatus(UUID orderId, OfferStatus status);

    boolean existsByOrderIdAndStatus(UUID orderId, OfferStatus status);

    long countByOrderIdAndStatus(UUID orderId, OfferStatus status);

    List<DispatchOffer> findByRiderIdAndStatus(UUID riderId, OfferStatus status);

    List<DispatchOffer> findByStatusAndExpiresAtBefore(OfferStatus status, Instant now);

    Optional<DispatchOffer> findByOrderIdAndAttemptNumber(UUID orderId, int attemptNumber);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM DispatchOffer o WHERE o.id = :id")
    Optional<DispatchOffer> findByIdForUpdate(@Param("id") UUID id);

    @Query("SELECT COALESCE(MAX(o.attemptNumber), 0) FROM DispatchOffer o WHERE o.order.id = :orderId")
    int findMaxAttemptNumberByOrderId(@Param("orderId") UUID orderId);

    @Query("""
            SELECT d FROM DispatchOffer d
            JOIN FETCH d.order o
            WHERE d.rider.id = :riderId
              AND d.status = com.tomato_live.backend.models.OfferStatus.PENDING
              AND d.expiresAt > :now
              AND o.status = com.tomato_live.backend.models.OrderStatus.READY
              AND o.assignedRider IS NULL
            ORDER BY d.expiresAt ASC
            """)
    List<DispatchOffer> findActivePendingOffersForRider(
            @Param("riderId") UUID riderId,
            @Param("now") Instant now
    );

    @Query("""
            SELECT d.rider.id AS riderId, COUNT(d) AS pendingCount
            FROM DispatchOffer d
            WHERE d.rider.id IN :riderIds
              AND d.status = com.tomato_live.backend.models.OfferStatus.PENDING
              AND d.expiresAt > :now
            GROUP BY d.rider.id
            """)
    List<RiderPendingOfferCount> countUnexpiredPendingOffersByRiderIds(
            @Param("riderIds") Collection<UUID> riderIds,
            @Param("now") Instant now
    );

    @Query("""
            SELECT COUNT(d) FROM DispatchOffer d
            WHERE d.rider.id = :riderId
              AND d.status = com.tomato_live.backend.models.OfferStatus.PENDING
              AND d.expiresAt > :now
            """)
    long countUnexpiredPendingOffersForRider(
            @Param("riderId") UUID riderId,
            @Param("now") Instant now
    );

    @Query("SELECT d.rider.id AS riderId, d.order.id AS orderId FROM DispatchOffer d WHERE d.id = :id")
    Optional<OfferOwnershipProjection> findOwnershipById(@Param("id") UUID id);

    interface OfferOwnershipProjection {
        UUID getRiderId();
        UUID getOrderId();
    }

    interface RiderPendingOfferCount {
        UUID getRiderId();
        long getPendingCount();
    }
}
