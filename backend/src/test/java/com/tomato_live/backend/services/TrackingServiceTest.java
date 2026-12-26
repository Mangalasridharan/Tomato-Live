package com.tomato_live.backend.services;

import com.tomato_live.backend.events.OrderStatusChangedEvent;
import com.tomato_live.backend.events.RiderAssignedEvent;
import com.tomato_live.backend.events.RiderLocationUpdatedEvent;
import com.tomato_live.backend.models.DispatchStatus;
import com.tomato_live.backend.models.Order;
import com.tomato_live.backend.models.OrderStatus;
import com.tomato_live.backend.models.PaymentStatus;
import com.tomato_live.backend.models.Restaurant;
import com.tomato_live.backend.models.Rider;
import com.tomato_live.backend.models.User;
import com.tomato_live.backend.models.UserRole;
import com.tomato_live.backend.repositories.OrderRepository;
import com.tomato_live.backend.services.OrderService.ForbiddenException;
import com.tomato_live.backend.services.OrderService.ResourceNotFoundException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TrackingServiceTest {

    @Mock private OrderRepository orderRepository;
    @Mock private StringRedisTemplate stringRedisTemplate;
    @Mock private ValueOperations<String, String> valueOperations;
    @Mock private HashOperations<String, Object, Object> hashOperations;

    private TrackingEmitterRegistry registry;
    private TrackingService trackingService;
    private User customer;
    private User otherCustomer;
    private Restaurant restaurant;
    private Rider rider;
    private Order order;

    @BeforeEach
    void setUp() {
        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(stringRedisTemplate.opsForHash()).thenReturn(hashOperations);

        registry = new TrackingEmitterRegistry(60_000L);
        EtaService etaService = new EtaService(20.0, 1.3, 900L, 120L);
        trackingService = new TrackingService(orderRepository, stringRedisTemplate, registry, etaService);

        customer = User.builder().id(UUID.randomUUID()).role(UserRole.CUSTOMER).enabled(true).build();
        otherCustomer = User.builder().id(UUID.randomUUID()).role(UserRole.CUSTOMER).enabled(true).build();

        restaurant = new Restaurant();
        restaurant.setId(UUID.randomUUID());
        restaurant.setName("Spice Route");
        restaurant.setLatitude(12.9719);
        restaurant.setLongitude(77.6412);

        rider = Rider.builder().id(UUID.randomUUID()).build();

        order = Order.builder()
                .id(UUID.randomUUID())
                .customer(customer)
                .restaurant(restaurant)
                .status(OrderStatus.PLACED)
                .paymentStatus(PaymentStatus.PAID)
                .dispatchStatus(DispatchStatus.NOT_STARTED)
                .deliveryLatitude(12.9352)
                .deliveryLongitude(77.6245)
                .updatedAt(Instant.now())
                .build();
    }

    @AfterEach
    void tearDown() {
        registry.shutdown();
    }

    @Test
    void owningCustomerCanSubscribeAndMultipleTabsAreSupported() {
        when(orderRepository.findByIdWithTrackingDetails(order.getId())).thenReturn(Optional.of(order));

        SseEmitter tab1 = trackingService.subscribe(order.getId(), customer);
        SseEmitter tab2 = trackingService.subscribe(order.getId(), customer);

        assertNotNull(tab1);
        assertNotNull(tab2);
        assertEquals(2, registry.getSubscriberCount(order.getId()));
    }

    @Test
    void unauthorizedCustomerAndMissingOrderAreRejectedBeforeOpeningStream() {
        when(orderRepository.findByIdWithTrackingDetails(order.getId())).thenReturn(Optional.of(order));
        assertThrows(ForbiddenException.class, () -> trackingService.subscribe(order.getId(), otherCustomer));
        assertEquals(0, registry.getSubscriberCount(order.getId()));

        UUID missingId = UUID.randomUUID();
        when(orderRepository.findByIdWithTrackingDetails(missingId)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> trackingService.subscribe(missingId, customer));
    }

    @Test
    void nonCustomerRoleIsRejected() {
        User riderUser = User.builder().id(UUID.randomUUID()).role(UserRole.RIDER).enabled(true).build();
        assertThrows(ForbiddenException.class, () -> trackingService.subscribe(order.getId(), riderUser));
        verifyNoInteractions(orderRepository);
    }

    @Test
    void riderAssignedLinksRiderAndUnrelatedRiderMovementIsIgnored() {
        when(orderRepository.findByIdWithTrackingDetails(order.getId())).thenReturn(Optional.of(order));
        trackingService.subscribe(order.getId(), customer);

        when(valueOperations.get(RiderLocationService.presenceKey(rider.getId().toString())))
                .thenReturn(Instant.now().toString());
        when(hashOperations.entries(RiderLocationService.locationKey(rider.getId().toString())))
                .thenReturn(Map.of("lat", "12.9716", "lng", "77.5946", "updatedAt", Instant.now().toString()));

        trackingService.onRiderAssigned(new RiderAssignedEvent(
                order.getId(), rider.getId(), DispatchStatus.ASSIGNED, Instant.now()
        ));

        assertTrue(registry.getTrackedOrderIdsForRider(rider.getId()).contains(order.getId()));
        assertTrue(registry.getTrackedOrderIdsForRider(UUID.randomUUID()).isEmpty());
    }

    @Test
    void offlineAndReturningRiderTransitionsAreTrackedOncePerChange() {
        order.setAssignedRider(rider);
        order.setStatus(OrderStatus.PICKED_UP);
        when(orderRepository.findByIdWithTrackingDetails(order.getId())).thenReturn(Optional.of(order));
        when(valueOperations.get(RiderLocationService.presenceKey(rider.getId().toString())))
                .thenReturn(Instant.now().toString());
        when(hashOperations.entries(RiderLocationService.locationKey(rider.getId().toString())))
                .thenReturn(Map.of("lat", "12.96", "lng", "77.63", "updatedAt", Instant.now().toString()));

        trackingService.subscribe(order.getId(), customer);

        // First offline check marks rider offline
        when(valueOperations.multiGet(anyList())).thenReturn(Arrays.asList((String) null));
        trackingService.checkTrackedRiderPresence();
        assertFalse(registry.markRiderOfflineIfNotAlready(rider.getId()));

        // Valid location update clears offline flag (rider returns)
        trackingService.onRiderLocationUpdated(new RiderLocationUpdatedEvent(
                rider.getId(), 12.95, 77.63, Instant.now()
        ));
        assertTrue(registry.markRiderOfflineIfNotAlready(rider.getId()));
    }

    @Test
    void terminalOrderStatusRemovesSubscribersAndRiderAssociation() throws Exception {
        order.setAssignedRider(rider);
        order.setStatus(OrderStatus.PICKED_UP);
        when(orderRepository.findByIdWithTrackingDetails(order.getId())).thenReturn(Optional.of(order));
        trackingService.subscribe(order.getId(), customer);
        assertEquals(1, registry.getSubscriberCount(order.getId()));
        assertFalse(registry.getTrackedOrderIdsForRider(rider.getId()).isEmpty());

        trackingService.onOrderStatusChanged(new OrderStatusChangedEvent(
                order.getId(), OrderStatus.DELIVERED, Instant.now()
        ));

        // Give the striped async delivery executor a moment to process terminal cleanup
        Thread.sleep(150);
        assertEquals(0, registry.getSubscriberCount(order.getId()));
        assertTrue(registry.getTrackedOrderIdsForRider(rider.getId()).isEmpty());
    }

    @Test
    void deliveredAndCancelledOrderReconnectNeverTouchesRedisOrExposesRiderLocation() {
        order.setAssignedRider(rider);
        order.setStatus(OrderStatus.DELIVERED);
        order.setDeliveredAt(Instant.now().minusSeconds(300));
        when(orderRepository.findByIdWithTrackingDetails(order.getId())).thenReturn(Optional.of(order));

        trackingService.subscribe(order.getId(), customer);

        verifyNoInteractions(valueOperations, hashOperations);
        assertEquals(0, registry.getSubscriberCount(order.getId()));
        assertTrue(registry.getTrackedOrderIdsForRider(rider.getId()).isEmpty());

        order.setStatus(OrderStatus.CANCELLED);
        trackingService.subscribe(order.getId(), customer);

        verifyNoInteractions(valueOperations, hashOperations);
        assertEquals(0, registry.getSubscriberCount(order.getId()));
        assertTrue(registry.getTrackedOrderIdsForRider(rider.getId()).isEmpty());
    }

    @Test
    void terminalTransitionDuringSubscriptionCleansUpWithoutTouchingRedis() {
        Order activeCopy = Order.builder()
                .id(order.getId())
                .customer(customer)
                .restaurant(restaurant)
                .assignedRider(rider)
                .status(OrderStatus.PICKED_UP)
                .paymentStatus(PaymentStatus.PAID)
                .dispatchStatus(DispatchStatus.ASSIGNED)
                .deliveryLatitude(12.9352)
                .deliveryLongitude(77.6245)
                .updatedAt(Instant.now())
                .build();
        Order deliveredCopy = Order.builder()
                .id(order.getId())
                .customer(customer)
                .restaurant(restaurant)
                .assignedRider(rider)
                .status(OrderStatus.DELIVERED)
                .paymentStatus(PaymentStatus.PAID)
                .dispatchStatus(DispatchStatus.ASSIGNED)
                .deliveryLatitude(12.9352)
                .deliveryLongitude(77.6245)
                .deliveredAt(Instant.now())
                .updatedAt(Instant.now())
                .build();

        when(orderRepository.findByIdWithTrackingDetails(order.getId()))
                .thenReturn(Optional.of(activeCopy), Optional.of(deliveredCopy));

        trackingService.subscribe(order.getId(), customer);

        verifyNoInteractions(valueOperations, hashOperations);
        assertEquals(0, registry.getSubscriberCount(order.getId()));
        assertTrue(registry.getTrackedOrderIdsForRider(rider.getId()).isEmpty());
    }

    @Test
    void riderAssignmentDuringSubscriptionBindsRiderFromFreshState() {
        Order unassignedCopy = Order.builder()
                .id(order.getId())
                .customer(customer)
                .restaurant(restaurant)
                .assignedRider(null)
                .status(OrderStatus.READY)
                .paymentStatus(PaymentStatus.PAID)
                .dispatchStatus(DispatchStatus.SEARCHING)
                .deliveryLatitude(12.9352)
                .deliveryLongitude(77.6245)
                .updatedAt(Instant.now())
                .build();
        Order assignedCopy = Order.builder()
                .id(order.getId())
                .customer(customer)
                .restaurant(restaurant)
                .assignedRider(rider)
                .status(OrderStatus.READY)
                .paymentStatus(PaymentStatus.PAID)
                .dispatchStatus(DispatchStatus.ASSIGNED)
                .deliveryLatitude(12.9352)
                .deliveryLongitude(77.6245)
                .updatedAt(Instant.now())
                .build();

        when(orderRepository.findByIdWithTrackingDetails(order.getId()))
                .thenReturn(Optional.of(unassignedCopy), Optional.of(assignedCopy));
        when(valueOperations.get(RiderLocationService.presenceKey(rider.getId().toString())))
                .thenReturn(Instant.now().toString());
        when(hashOperations.entries(RiderLocationService.locationKey(rider.getId().toString())))
                .thenReturn(Map.of("lat", "12.97", "lng", "77.64", "updatedAt", Instant.now().toString()));

        trackingService.subscribe(order.getId(), customer);

        assertTrue(registry.getTrackedOrderIdsForRider(rider.getId()).contains(order.getId()));
    }
}
