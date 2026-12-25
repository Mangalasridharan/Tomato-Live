package com.tomato_live.backend.repositories;

import com.tomato_live.backend.models.Restaurant;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RestaurantRepository extends JpaRepository<Restaurant, UUID> {

    Optional<Restaurant> findByUserId(UUID userId);

    boolean existsByUserId(UUID userId);

    List<Restaurant> findByActiveTrue();
}
