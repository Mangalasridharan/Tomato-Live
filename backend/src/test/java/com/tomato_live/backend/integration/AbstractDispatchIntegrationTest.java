package com.tomato_live.backend.integration;

import com.tomato_live.backend.models.DispatchOffer;
import com.tomato_live.backend.models.DispatchStatus;
import com.tomato_live.backend.models.OfferStatus;
import com.tomato_live.backend.models.Order;
import com.tomato_live.backend.models.OrderStatus;
import com.tomato_live.backend.models.PaymentStatus;
import com.tomato_live.backend.models.Restaurant;
import com.tomato_live.backend.models.Rider;
import com.tomato_live.backend.models.User;
import com.tomato_live.backend.models.UserRole;
import com.tomato_live.backend.repositories.DispatchOfferRepository;
import com.tomato_live.backend.repositories.OrderRepository;
import com.tomato_live.backend.repositories.OutboxEventRepository;
import com.tomato_live.backend.repositories.RestaurantRepository;
import com.tomato_live.backend.repositories.RiderRepository;
import com.tomato_live.backend.repositories.UserRepository;
import com.tomato_live.backend.services.RiderLocationService;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import org.testcontainers.utility.DockerImageName;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Shared isolated Testcontainers base for real PostgreSQL 17 + Redis 7 + RabbitMQ integration tests.
 * Uses Flyway V1 migration + Hibernate schema validation, dynamic ports, and disables AI calls.
 * Never connects to developer or production infrastructure.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
public abstract class AbstractDispatchIntegrationTest {

    static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(DockerImageName.parse("postgres:17-alpine"))
                    .withDatabaseName("tomato_live_it")
                    .withUsername("tomato_it")
                    .withPassword("tomato_it_pass");

    static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
                    .withExposedPorts(6379);

    static final RabbitMQContainer RABBITMQ =
            new RabbitMQContainer(DockerImageName.parse("rabbitmq:3.13-management-alpine"));

    static {
        POSTGRES.start();
        REDIS.start();
        RABBITMQ.start();
    }

    @DynamicPropertySource
    static void registerDynamicProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "15");
        registry.add("spring.datasource.hikari.minimum-idle", () -> "5");

        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.flyway.baseline-on-migrate", () -> "false");
        registry.add("spring.flyway.locations", () -> "classpath:db/migration");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.jpa.open-in-view", () -> "false");

        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("spring.data.redis.password", () -> "");
        registry.add("spring.data.redis.database", () -> "0");

        registry.add("spring.rabbitmq.host", RABBITMQ::getHost);
        registry.add("spring.rabbitmq.port", RABBITMQ::getAmqpPort);
        registry.add("spring.rabbitmq.username", RABBITMQ::getAdminUsername);
        registry.add("spring.rabbitmq.password", RABBITMQ::getAdminPassword);
        registry.add("spring.rabbitmq.virtual-host", () -> "/");

        registry.add("jwt.secret", () -> "dGVzdC1qd3Qtc2VjcmV0LWZvci10ZXN0Y29udGFpbmVycy1pbnRlZ3JhdGlvbi0xMjM0NTY=");
        registry.add("app.payment.webhook-secret", () -> "whsec_integration_test_only");
        registry.add("app.evaluation.enabled", () -> "false");
        registry.add("app.ai.support.enabled", () -> "false");
        registry.add("spring.ai.model.chat", () -> "none");
        registry.add("spring.ai.google.genai.api-key", () -> "");

        registry.add("app.dispatch.enabled", () -> "true");
        registry.add("app.dispatch.worker-concurrency", () -> "4-6");
        registry.add("app.dispatch.expiry-concurrency", () -> "1-2");
        registry.add("app.dispatch.prefetch", () -> "5");
        registry.add("app.dispatch.offer-expiry-seconds", () -> "30");
        registry.add("app.dispatch.retry-backoff-seconds", () -> "1");
        registry.add("app.dispatch.outbox.poll-ms", () -> "60000");
        registry.add("app.rider.presence-ttl-seconds", () -> "60");
    }

    @Autowired protected UserRepository userRepository;
    @Autowired protected RestaurantRepository restaurantRepository;
    @Autowired protected RiderRepository riderRepository;
    @Autowired protected OrderRepository orderRepository;
    @Autowired protected DispatchOfferRepository dispatchOfferRepository;
    @Autowired protected OutboxEventRepository outboxEventRepository;
    @Autowired protected RiderLocationService riderLocationService;
    @Autowired protected StringRedisTemplate stringRedisTemplate;
    @Autowired protected JdbcTemplate jdbcTemplate;

    @AfterEach
    void cleanupAfterTest() {
        assertAllDatabaseInvariants();
        jdbcTemplate.execute("DELETE FROM outbox_events");
        jdbcTemplate.execute("DELETE FROM payment_events");
        jdbcTemplate.execute("DELETE FROM dispatch_offers");
        jdbcTemplate.execute("DELETE FROM order_items");
        jdbcTemplate.execute("DELETE FROM orders");
        jdbcTemplate.execute("DELETE FROM menu_items");
        jdbcTemplate.execute("DELETE FROM riders");
        jdbcTemplate.execute("DELETE FROM restaurants");
        jdbcTemplate.execute("DELETE FROM users");
        var keys = stringRedisTemplate.keys("tomato:*");
        if (keys != null && !keys.isEmpty()) {
            stringRedisTemplate.delete(keys);
        }
    }

    protected User createUser(UserRole role, boolean enabled) {
        String id = UUID.randomUUID().toString();
        User user = User.builder()
                .name(role.name() + "-" + id.substring(0, 8))
                .email(role.name().toLowerCase() + "-" + id + "@test.local")
                .passwordHash("$2a$10$dummyHashForIntegrationTestingOnly123456789012345678")
                .role(role)
                .enabled(enabled)
                .build();
        return userRepository.saveAndFlush(user);
    }

    protected Restaurant createRestaurant(double lat, double lng) {
        User owner = createUser(UserRole.RESTAURANT, true);
        Restaurant restaurant = new Restaurant();
        restaurant.setUser(owner);
        restaurant.setName("Test Kitchen " + UUID.randomUUID().toString().substring(0, 6));
        restaurant.setAddress("123 Integration Rd");
        restaurant.setLatitude(lat);
        restaurant.setLongitude(lng);
        restaurant.setActive(true);
        return restaurantRepository.saveAndFlush(restaurant);
    }

    protected Rider createRider(int capacity, boolean active, boolean userEnabled) {
        User user = createUser(UserRole.RIDER, userEnabled);
        Rider rider = Rider.builder()
                .user(user)
                .capacity(capacity)
                .activeOrders(0)
                .active(active)
                .build();
        return riderRepository.saveAndFlush(rider);
    }

    protected void seedRiderLocation(Rider rider, double lat, double lng) {
        String riderId = rider.getId().toString();
        String now = Instant.now().toString();
        stringRedisTemplate.opsForGeo().add(
                RiderLocationService.RIDERS_GEO_KEY,
                new org.springframework.data.geo.Point(lng, lat),
                riderId
        );
        stringRedisTemplate.opsForValue().set(
                RiderLocationService.presenceKey(riderId),
                now,
                java.time.Duration.ofSeconds(60)
        );
        stringRedisTemplate.opsForHash().putAll(
                RiderLocationService.locationKey(riderId),
                java.util.Map.of("lat", Double.toString(lat), "lng", Double.toString(lng), "updatedAt", now)
        );
    }

    protected Order createReadyOrder(Restaurant restaurant, int dispatchGeneration) {
        User customer = createUser(UserRole.CUSTOMER, true);
        Order order = Order.builder()
                .customer(customer)
                .restaurant(restaurant)
                .status(OrderStatus.READY)
                .paymentStatus(PaymentStatus.PAID)
                .dispatchStatus(DispatchStatus.SEARCHING)
                .dispatchGeneration(dispatchGeneration)
                .total(new BigDecimal("450.00"))
                .deliveryAddress("Customer Street 1")
                .deliveryLatitude(12.9352)
                .deliveryLongitude(77.6245)
                .idempotencyKey("idem-" + UUID.randomUUID())
                .requestHash("a".repeat(64))
                .readyAt(Instant.now())
                .build();
        return orderRepository.saveAndFlush(order);
    }

    protected DispatchOffer createPendingOffer(Order order, Rider rider, int attempt, Instant expiresAt) {
        order.setDispatchStatus(DispatchStatus.OFFER_PENDING);
        orderRepository.saveAndFlush(order);

        Instant now = Instant.now();
        return dispatchOfferRepository.saveAndFlush(DispatchOffer.builder()
                .order(order)
                .rider(rider)
                .status(OfferStatus.PENDING)
                .attemptNumber(attempt)
                .distanceMeters(250.0)
                .createdAt(now)
                .expiresAt(expiresAt)
                .build());
    }

    /**
     * Independently queries PostgreSQL to verify all 8 concurrency and dispatch invariants.
     * Excludes historical DELIVERED and CANCELLED orders when reconciling active_orders.
     */
    protected void assertAllDatabaseInvariants() {
        Integer duplicateAccepted = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM (
                    SELECT order_id FROM dispatch_offers
                    WHERE status = 'ACCEPTED'
                    GROUP BY order_id HAVING COUNT(*) > 1
                ) t
                """, Integer.class);
        assertEquals(0, duplicateAccepted, "Duplicate accepted offers per order must be 0");

        Integer duplicatePending = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM (
                    SELECT order_id FROM dispatch_offers
                    WHERE status = 'PENDING'
                    GROUP BY order_id HAVING COUNT(*) > 1
                ) t
                """, Integer.class);
        assertEquals(0, duplicatePending, "Duplicate pending offers per order must be 0");

        Integer capacityViolations = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM riders WHERE active_orders > capacity",
                Integer.class
        );
        assertEquals(0, capacityViolations, "Rider capacity violations must be 0");

        Integer negativeActiveOrders = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM riders WHERE active_orders < 0",
                Integer.class
        );
        assertEquals(0, negativeActiveOrders, "Negative rider active_orders must be 0");

        Integer activeOrderDiscrepancies = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM riders r
                WHERE r.active_orders <> (
                    SELECT COUNT(*) FROM orders o
                    WHERE o.rider_id = r.id
                      AND o.status IN ('READY', 'PICKED_UP')
                )
                """, Integer.class);
        assertEquals(0, activeOrderDiscrepancies,
                "Rider active_orders must match actual active assigned orders (READY/PICKED_UP)");

        Integer acceptedExpired = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM dispatch_offers
                WHERE status = 'ACCEPTED' AND responded_at IS NOT NULL AND responded_at >= expires_at
                """, Integer.class);
        assertEquals(0, acceptedExpired, "Accepted expired offers must be 0");

        Integer illegalTerminalAssignments = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM orders
                WHERE status = 'CANCELLED' AND dispatch_status = 'ASSIGNED'
                """, Integer.class);
        assertEquals(0, illegalTerminalAssignments, "Illegal active assignments on CANCELLED orders must be 0");

        Integer stalePendingOnTerminal = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM dispatch_offers d
                JOIN orders o ON o.id = d.order_id
                WHERE o.status IN ('DELIVERED', 'CANCELLED') AND d.status = 'PENDING'
                """, Integer.class);
        assertEquals(0, stalePendingOnTerminal, "Stale pending offers on terminal orders must be 0");
    }
}
