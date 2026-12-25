package com.tomato_live.backend.services;

import com.tomato_live.backend.dto.EvaluationRequest;
import com.tomato_live.backend.dto.EvaluationResponse;
import com.tomato_live.backend.dto.EvaluationResponse.CustomerActor;
import com.tomato_live.backend.dto.EvaluationResponse.RestaurantActor;
import com.tomato_live.backend.dto.EvaluationResponse.RiderActor;
import com.tomato_live.backend.models.MenuItem;
import com.tomato_live.backend.models.Restaurant;
import com.tomato_live.backend.models.Rider;
import com.tomato_live.backend.models.User;
import com.tomato_live.backend.models.UserRole;
import com.tomato_live.backend.repositories.MenuItemRepository;
import com.tomato_live.backend.repositories.RestaurantRepository;
import com.tomato_live.backend.repositories.RiderRepository;
import com.tomato_live.backend.repositories.UserRepository;
import com.tomato_live.backend.security.JwtService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

@Service
public class EvaluationService {

    private static final int MAX_ACTORS_PER_TYPE = 500;
    private static final int MAX_RIDER_CAPACITY = 20;
    private static final int DEFAULT_RIDER_CAPACITY = 2;
    private static final double COORD_OFFSET_DEGREES = 0.02; // ~2.2 km

    private final UserRepository userRepository;
    private final RestaurantRepository restaurantRepository;
    private final MenuItemRepository menuItemRepository;
    private final RiderRepository riderRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    public EvaluationService(
            UserRepository userRepository,
            RestaurantRepository restaurantRepository,
            MenuItemRepository menuItemRepository,
            RiderRepository riderRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService
    ) {
        this.userRepository = userRepository;
        this.restaurantRepository = restaurantRepository;
        this.menuItemRepository = menuItemRepository;
        this.riderRepository = riderRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
    }

    @Transactional
    public EvaluationResponse createActors(EvaluationRequest request) {
        validateRequest(request);

        int riderCount = request.riders() != null ? request.riders() : 0;
        int restaurantCount = request.restaurants() != null ? request.restaurants() : 0;
        int customerCount = request.customers() != null ? request.customers() : 0;
        int riderCapacity = request.riderCapacity() != null ? request.riderCapacity() : DEFAULT_RIDER_CAPACITY;

        double baseLat = request.near().lat();
        double baseLng = request.near().lng();
        String batchId = UUID.randomUUID().toString().substring(0, 8);

        // Compute one valid BCrypt hash per batch to avoid multi-second latency on large actor sets
        String sharedPasswordHash = passwordEncoder.encode(UUID.randomUUID().toString());

        List<CustomerActor> customers = new ArrayList<>(customerCount);
        for (int i = 0; i < customerCount; i++) {
            String suffix = batchId + "-c" + i + "-" + shortId();
            User user = userRepository.save(User.builder()
                    .name("Eval Customer " + suffix)
                    .email("eval.customer." + suffix + "@eval.tomatolive.local")
                    .passwordHash(sharedPasswordHash)
                    .role(UserRole.CUSTOMER)
                    .enabled(true)
                    .build());

            String token = jwtService.generateToken(user);
            customers.add(new CustomerActor(user.getId(), token));
        }

        List<RestaurantActor> restaurants = new ArrayList<>(restaurantCount);
        for (int i = 0; i < restaurantCount; i++) {
            String suffix = batchId + "-rest" + i + "-" + shortId();
            User user = userRepository.save(User.builder()
                    .name("Eval Restaurant Owner " + suffix)
                    .email("eval.restaurant." + suffix + "@eval.tomatolive.local")
                    .passwordHash(sharedPasswordHash)
                    .role(UserRole.RESTAURANT)
                    .enabled(true)
                    .build());

            Restaurant restaurant = new Restaurant();
            restaurant.setUser(user);
            restaurant.setName("Eval Restaurant " + suffix);
            restaurant.setAddress("Eval Street " + (i + 1) + ", Test Area");
            restaurant.setLatitude(nearbyCoord(baseLat, -90.0, 90.0));
            restaurant.setLongitude(nearbyCoord(baseLng, -180.0, 180.0));
            restaurant.setActive(true);
            restaurant = restaurantRepository.save(restaurant);

            menuItemRepository.saveAll(List.of(
                    MenuItem.builder()
                            .restaurant(restaurant)
                            .name("Eval Classic Meal")
                            .description("Default evaluation main dish")
                            .price(new BigDecimal("225.00"))
                            .category("Mains")
                            .vegetarian(true)
                            .available(true)
                            .build(),
                    MenuItem.builder()
                            .restaurant(restaurant)
                            .name("Eval Masala Bowl")
                            .description("Default evaluation combo bowl")
                            .price(new BigDecimal("180.00"))
                            .category("Combos")
                            .vegetarian(false)
                            .available(true)
                            .build()
            ));

            String token = jwtService.generateToken(user);
            restaurants.add(new RestaurantActor(restaurant.getId(), token));
        }

        List<RiderActor> riders = new ArrayList<>(riderCount);
        for (int i = 0; i < riderCount; i++) {
            String suffix = batchId + "-r" + i + "-" + shortId();
            User user = userRepository.save(User.builder()
                    .name("Eval Rider " + suffix)
                    .email("eval.rider." + suffix + "@eval.tomatolive.local")
                    .passwordHash(sharedPasswordHash)
                    .role(UserRole.RIDER)
                    .enabled(true)
                    .build());

            Rider rider = riderRepository.save(Rider.builder()
                    .user(user)
                    .capacity(riderCapacity)
                    .activeOrders(0)
                    .active(true)
                    .build());

            String token = jwtService.generateToken(user);
            riders.add(new RiderActor(rider.getId(), token, rider.getCapacity()));
        }

        return new EvaluationResponse(riders, restaurants, customers);
    }

    private void validateRequest(EvaluationRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Request body is required");
        }

        validateCount("riders", request.riders());
        validateCount("restaurants", request.restaurants());
        validateCount("customers", request.customers());

        if (request.near() == null || request.near().lat() == null || request.near().lng() == null) {
            throw new IllegalArgumentException("near.lat and near.lng are required");
        }

        double lat = request.near().lat();
        double lng = request.near().lng();
        if (!Double.isFinite(lat) || lat < -90.0 || lat > 90.0) {
            throw new IllegalArgumentException("near.lat must be between -90 and 90");
        }
        if (!Double.isFinite(lng) || lng < -180.0 || lng > 180.0) {
            throw new IllegalArgumentException("near.lng must be between -180 and 180");
        }

        if (request.riderCapacity() != null) {
            int cap = request.riderCapacity();
            if (cap < 1 || cap > MAX_RIDER_CAPACITY) {
                throw new IllegalArgumentException("rider_capacity must be between 1 and " + MAX_RIDER_CAPACITY);
            }
        }
    }

    private void validateCount(String field, Integer value) {
        if (value == null) {
            return;
        }
        if (value < 0 || value > MAX_ACTORS_PER_TYPE) {
            throw new IllegalArgumentException(field + " must be between 0 and " + MAX_ACTORS_PER_TYPE);
        }
    }

    private double nearbyCoord(double base, double min, double max) {
        double delta = ThreadLocalRandom.current().nextDouble(-COORD_OFFSET_DEGREES, COORD_OFFSET_DEGREES);
        return Math.max(min, Math.min(max, base + delta));
    }

    private String shortId() {
        return UUID.randomUUID().toString().substring(0, 6);
    }
}
