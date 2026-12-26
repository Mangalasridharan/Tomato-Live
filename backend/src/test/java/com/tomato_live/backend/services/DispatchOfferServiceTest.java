package com.tomato_live.backend.services;

import com.tomato_live.backend.dto.OfferAcceptResponse;
import com.tomato_live.backend.dto.RiderOffersResponse;
import com.tomato_live.backend.models.DispatchOffer;
import com.tomato_live.backend.models.DispatchStatus;
import com.tomato_live.backend.models.OfferStatus;
import com.tomato_live.backend.models.Order;
import com.tomato_live.backend.models.OrderStatus;
import com.tomato_live.backend.models.Rider;
import com.tomato_live.backend.models.User;
import com.tomato_live.backend.models.UserRole;
import com.tomato_live.backend.repositories.DispatchOfferRepository;
import com.tomato_live.backend.repositories.DispatchOfferRepository.OfferOwnershipProjection;
import com.tomato_live.backend.repositories.OrderRepository;
import com.tomato_live.backend.repositories.RiderRepository;
import com.tomato_live.backend.services.DispatchOfferService.OfferConflictException;
import com.tomato_live.backend.services.RiderLocationService.ForbiddenException;
import com.tomato_live.backend.services.RiderLocationService.ResourceNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DispatchOfferServiceTest {

    @Mock private RiderRepository riderRepository;
    @Mock private OrderRepository orderRepository;
    @Mock private DispatchOfferRepository dispatchOfferRepository;
    @Mock private DispatchService dispatchService;
    @Mock private StringRedisTemplate stringRedisTemplate;
    @Mock private ValueOperations<String, String> valueOperations;
    @Mock private org.springframework.context.ApplicationEventPublisher eventPublisher;
    @Mock private PlatformTransactionManager transactionManager;

    private DispatchOfferService service;
    private ObjectMapper objectMapper;
    private User riderUser;
    private Rider rider;
    private Order readyOrder;
    private DispatchOffer pendingOffer;

    @BeforeEach
    void setUp() {
        lenient().when(transactionManager.getTransaction(any())).thenAnswer(inv -> new SimpleTransactionStatus());
        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(dispatchService.getInitialRadiusKm()).thenReturn(3.0);
        lenient().when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(dispatchOfferRepository.save(any(DispatchOffer.class))).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(riderRepository.save(any(Rider.class))).thenAnswer(inv -> inv.getArgument(0));

        service = new DispatchOfferService(
                riderRepository,
                orderRepository,
                dispatchOfferRepository,
                dispatchService,
                stringRedisTemplate,
                eventPublisher,
                transactionManager,
                60L
        );
        objectMapper = new ObjectMapper();

        riderUser = User.builder().id(UUID.randomUUID()).role(UserRole.RIDER).enabled(true).build();
        rider = Rider.builder().id(UUID.randomUUID()).user(riderUser).capacity(2).activeOrders(0).active(true).build();
        readyOrder = Order.builder()
                .id(UUID.randomUUID())
                .status(OrderStatus.READY)
                .dispatchStatus(DispatchStatus.OFFER_PENDING)
                .dispatchGeneration(1)
                .build();
        pendingOffer = DispatchOffer.builder()
                .id(UUID.randomUUID())
                .order(readyOrder)
                .rider(rider)
                .status(OfferStatus.PENDING)
                .expiresAt(Instant.now().plusSeconds(25))
                .build();
    }

    private OfferOwnershipProjection projection(UUID riderId, UUID orderId) {
        return new OfferOwnershipProjection() {
            @Override public UUID getRiderId() { return riderId; }
            @Override public UUID getOrderId() { return orderId; }
        };
    }

    private void stubLookupAndLocks(String presenceTimestamp) {
        when(riderRepository.findOwnerUserIdById(rider.getId())).thenReturn(Optional.of(riderUser.getId()));
        when(dispatchOfferRepository.findOwnershipById(pendingOffer.getId()))
                .thenReturn(Optional.of(projection(rider.getId(), readyOrder.getId())));
        when(valueOperations.get(RiderLocationService.presenceKey(rider.getId().toString())))
                .thenReturn(presenceTimestamp);
        when(orderRepository.findByIdForUpdate(readyOrder.getId())).thenReturn(Optional.of(readyOrder));
        when(dispatchOfferRepository.findByIdForUpdate(pendingOffer.getId())).thenReturn(Optional.of(pendingOffer));
        when(riderRepository.findByIdForUpdate(rider.getId())).thenReturn(Optional.of(rider));
    }

    @Test
    void returnsExactMandatoryJsonForActiveOffers() {
        when(riderRepository.findOwnerUserIdById(rider.getId())).thenReturn(Optional.of(riderUser.getId()));
        when(dispatchOfferRepository.findActivePendingOffersForRider(eq(rider.getId()), any(Instant.class)))
                .thenReturn(List.of(pendingOffer));

        RiderOffersResponse response = service.getActiveOffersForRider(rider.getId(), riderUser);
        String json = objectMapper.writeValueAsString(response);

        assertEquals(1, response.offers().size());
        assertTrue(json.contains("\"offer_id\":\"" + pendingOffer.getId() + "\""));
        assertTrue(json.contains("\"order_id\":\"" + readyOrder.getId() + "\""));
        assertTrue(json.startsWith("{\"offers\":["));
    }

    @Test
    void returnsEmptyOffersJsonWhenNoneExist() {
        when(riderRepository.findOwnerUserIdById(rider.getId())).thenReturn(Optional.of(riderUser.getId()));
        when(dispatchOfferRepository.findActivePendingOffersForRider(eq(rider.getId()), any(Instant.class)))
                .thenReturn(List.of());

        RiderOffersResponse response = service.getActiveOffersForRider(rider.getId(), riderUser);
        assertEquals("{\"offers\":[]}", objectMapper.writeValueAsString(response));
    }

    @Test
    void rejectsOtherRiderAndNonRiderRole() {
        User otherRider = User.builder().id(UUID.randomUUID()).role(UserRole.RIDER).enabled(true).build();
        when(riderRepository.findOwnerUserIdById(rider.getId())).thenReturn(Optional.of(riderUser.getId()));
        assertThrows(ForbiddenException.class, () -> service.getActiveOffersForRider(rider.getId(), otherRider));
        assertThrows(ForbiddenException.class, () -> service.acceptOffer(rider.getId(), pendingOffer.getId(), otherRider));

        User customer = User.builder().id(UUID.randomUUID()).role(UserRole.CUSTOMER).enabled(true).build();
        assertThrows(ForbiddenException.class, () -> service.getActiveOffersForRider(rider.getId(), customer));
        assertThrows(ForbiddenException.class, () -> service.acceptOffer(rider.getId(), pendingOffer.getId(), customer));

        User restaurant = User.builder().id(UUID.randomUUID()).role(UserRole.RESTAURANT).enabled(true).build();
        assertThrows(ForbiddenException.class, () -> service.getActiveOffersForRider(rider.getId(), restaurant));
    }

    @Test
    void validOfferAcceptanceAssignsRiderKeepsOrderReadyAndIncrementsCapacity() {
        stubLookupAndLocks(Instant.now().toString());

        OfferAcceptResponse response = service.acceptOffer(rider.getId(), pendingOffer.getId(), riderUser);

        assertEquals(pendingOffer.getId(), response.offerId());
        assertEquals(readyOrder.getId(), response.orderId());
        assertEquals(rider.getId(), response.riderId());
        assertEquals(OfferStatus.ACCEPTED, response.status());
        assertEquals(OrderStatus.READY, response.orderStatus());
        assertEquals(DispatchStatus.ASSIGNED, response.dispatchStatus());
        assertEquals(rider.getId(), readyOrder.getAssignedRider().getId());
        assertNotNull(readyOrder.getAssignedAt());
        assertNotNull(pendingOffer.getRespondedAt());
        assertEquals(1, rider.getActiveOrders());
        assertEquals(2, readyOrder.getDispatchGeneration());
        verify(eventPublisher).publishEvent(any(com.tomato_live.backend.events.RiderAssignedEvent.class));
        // Confirms NO mutable Rider entity was loaded before write lock
        verify(riderRepository, never()).findByIdWithUser(any());
    }

    @Test
    void missingOfferThrowsNotFound() {
        when(riderRepository.findOwnerUserIdById(rider.getId())).thenReturn(Optional.of(riderUser.getId()));
        when(dispatchOfferRepository.findOwnershipById(pendingOffer.getId())).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.acceptOffer(rider.getId(), pendingOffer.getId(), riderUser));
    }

    @Test
    void expiredOfferIsMarkedExpiredAndTriggersRedispatchBeforeThrowingConflict() {
        pendingOffer.setExpiresAt(Instant.now().minusSeconds(1));
        stubLookupAndLocks(Instant.now().toString());

        assertThrows(OfferConflictException.class, () -> service.acceptOffer(rider.getId(), pendingOffer.getId(), riderUser));

        assertEquals(OfferStatus.EXPIRED, pendingOffer.getStatus());
        assertEquals(0, rider.getActiveOrders());
        assertNull(readyOrder.getAssignedRider());
        verify(eventPublisher, never()).publishEvent(any());
        verify(dispatchService).recordNextDispatchAttempt(eq(readyOrder), eq(3.0), eq(0), eq(0L), any(Instant.class));
    }

    @Test
    void stalePresenceTimestampIsRejectedAndTriggersRedispatch() {
        // Presence timestamp older than 60s TTL
        stubLookupAndLocks(Instant.now().minusSeconds(65).toString());

        assertThrows(OfferConflictException.class, () -> service.acceptOffer(rider.getId(), pendingOffer.getId(), riderUser));

        assertEquals(OfferStatus.CANCELLED, pendingOffer.getStatus());
        assertEquals(0, rider.getActiveOrders());
        assertNull(readyOrder.getAssignedRider());
        verify(dispatchService).recordNextDispatchAttempt(eq(readyOrder), eq(3.0), eq(0), eq(0L), any(Instant.class));
    }

    @Test
    void alreadyAcceptedCancelledOrderAndFullCapacityAreRejected() {
        String freshPresence = Instant.now().toString();
        pendingOffer.setStatus(OfferStatus.ACCEPTED);
        stubLookupAndLocks(freshPresence);
        assertThrows(OfferConflictException.class, () -> service.acceptOffer(rider.getId(), pendingOffer.getId(), riderUser));
        assertEquals(0, rider.getActiveOrders());

        pendingOffer.setStatus(OfferStatus.PENDING);
        readyOrder.setStatus(OrderStatus.CANCELLED);
        assertThrows(OfferConflictException.class, () -> service.acceptOffer(rider.getId(), pendingOffer.getId(), riderUser));

        readyOrder.setStatus(OrderStatus.READY);
        rider.setActiveOrders(2);
        assertThrows(OfferConflictException.class, () -> service.acceptOffer(rider.getId(), pendingOffer.getId(), riderUser));
        assertEquals(OfferStatus.CANCELLED, pendingOffer.getStatus());
        assertEquals(2, rider.getActiveOrders());
    }

    @Test
    void twoOrdersCompetingForOneRemainingRiderSlotAllowExactlyOne() throws Exception {
        rider.setActiveOrders(1);
        rider.setCapacity(2);

        Order order2 = Order.builder()
                .id(UUID.randomUUID())
                .status(OrderStatus.READY)
                .dispatchStatus(DispatchStatus.OFFER_PENDING)
                .dispatchGeneration(1)
                .build();
        DispatchOffer offer2 = DispatchOffer.builder()
                .id(UUID.randomUUID())
                .order(order2)
                .rider(rider)
                .status(OfferStatus.PENDING)
                .expiresAt(Instant.now().plusSeconds(25))
                .build();

        Object globalLock = new Object();
        when(riderRepository.findOwnerUserIdById(rider.getId())).thenReturn(Optional.of(riderUser.getId()));
        when(dispatchOfferRepository.findOwnershipById(pendingOffer.getId()))
                .thenReturn(Optional.of(projection(rider.getId(), readyOrder.getId())));
        when(dispatchOfferRepository.findOwnershipById(offer2.getId()))
                .thenReturn(Optional.of(projection(rider.getId(), order2.getId())));
        when(valueOperations.get(RiderLocationService.presenceKey(rider.getId().toString())))
                .thenReturn(Instant.now().toString());
        when(orderRepository.findByIdForUpdate(readyOrder.getId())).thenReturn(Optional.of(readyOrder));
        when(orderRepository.findByIdForUpdate(order2.getId())).thenReturn(Optional.of(order2));
        when(dispatchOfferRepository.findByIdForUpdate(pendingOffer.getId())).thenReturn(Optional.of(pendingOffer));
        when(dispatchOfferRepository.findByIdForUpdate(offer2.getId())).thenReturn(Optional.of(offer2));
        when(riderRepository.findByIdForUpdate(rider.getId())).thenReturn(Optional.of(rider));

        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(2);
        AtomicInteger wins = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(2);

        for (DispatchOffer offer : List.of(pendingOffer, offer2)) {
            pool.submit(() -> {
                try {
                    start.await();
                    synchronized (globalLock) {
                        service.acceptOffer(rider.getId(), offer.getId(), riderUser);
                    }
                    wins.incrementAndGet();
                } catch (OfferConflictException e) {
                    conflicts.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }

        start.countDown();
        done.await();
        pool.shutdown();

        assertEquals(1, wins.get());
        assertEquals(1, conflicts.get());
        assertEquals(2, rider.getActiveOrders());
        // The losing order must have been invalidated & queued for redispatch
        verify(dispatchService).recordNextDispatchAttempt(any(Order.class), eq(3.0), eq(0), eq(0L), any(Instant.class));
    }
}
