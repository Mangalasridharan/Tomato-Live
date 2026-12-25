package com.tomato_live.backend.repositories;

import com.tomato_live.backend.models.Rider;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RiderRepository extends JpaRepository<Rider, UUID> {

    Optional<Rider> findByUserId(UUID userId);

    boolean existsByUserId(UUID userId);

    List<Rider> findByActiveTrue();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM Rider r WHERE r.id = :id")
    Optional<Rider> findByIdForUpdate(@Param("id") UUID id);

    @Query("SELECT r FROM Rider r JOIN FETCH r.user WHERE r.id = :id")
    Optional<Rider> findByIdWithUser(@Param("id") UUID id);

    @Query("SELECT r FROM Rider r JOIN FETCH r.user WHERE r.id IN :ids")
    List<Rider> findAllByIdInWithUser(@Param("ids") Collection<UUID> ids);

    @Query("SELECT r.user.id FROM Rider r WHERE r.id = :id")
    Optional<UUID> findOwnerUserIdById(@Param("id") UUID id);
}
