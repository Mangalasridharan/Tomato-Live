package com.tomato_live.backend.services;

import com.tomato_live.backend.dto.DispatchEvent;
import com.tomato_live.backend.dto.NearbyRiderResponse;
import com.tomato_live.backend.models.DispatchOffer;
import com.tomato_live.backend.models.DispatchStatus;
import com.tomato_live.backend.models.OfferStatus;
import com.tomato_live.backend.models.Order;
import com.tomato_live.backend.models.OrderStatus;
import com.tomato_live.backend.models.OutboxEvent;
import com.tomato_live.backend.models.Restaurant;
import com.tomato_live.backend.models.Rider;
import com.tomato_live.backend.models.User;
import com.tomato_live.backend.models.UserRole;
import com.tomato_live.backend.repositories.DispatchOfferRepository;
import com.tomato_live.backend.repositories.OrderRepository;
import com.tomato_live.backend.repositories.OutboxEventRepository;
import com.tomato_live.backend.repositories.RiderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DispatchServiceTest {

    @Mock private OrderRepository orderRepository;
    @Mock private RiderRepository riderRepository;
    @Mock private DispatchOfferRepository dispatchOfferRepository;
    @Mock private OutboxEventRepository outboxEventRepository;
    @Mock private RiderSearchService riderSearchService;
    @Mock private PlatformTransactionManager transactionManager;

    private DispatchService dispatchService;
    private Restaurant restaurant;
    private Order readyOrder;
    private Rider rider;

    @BeforeEach
    void setUp() {
        lenient().when(transactionManager.getTransaction(any())).thenAnswer(inv -> new SimpleTransactionStatus());
        lenient().when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(dispatchOfferRepository.save(any(DispatchOffer.class))).thenAnswer(inv -> {
            DispatchOffer offer = inv.getArgument(0);
            if (offer.getId() == null) {
                offer.setId(UUID.randomUUID());
            }
            return offer;
        });
        lenient().when(outboxEventRepository.save(any(OutboxEvent.class))).thenAnswer(inv -> inv.getArgument(0));

        dispatchService = new DispatchService(
                orderRepository,
                riderRepository,
                dispatchOfferRepository,
                outboxEventRepository,
                riderSearchService,
                new ObjectMapper(),
                transactionManager,
                3.0, 5.0, 10.0, 30L, 5L
        );

        restaurant = new Restaurant();
        restaurant.setId(UUID.randomUUID());
        restaurant.setLatitude(12.9719);
        restaurant.setLongitude(77.6412);

        readyOrder = Order.builder()
                .id(UUID.randomUUID())
                .restaurant(restaurant)
                .status(OrderStatus.READY)
                .dispatchStatus(DispatchStatus.SEARCHING)
                .dispatchGeneration(1)
                .deliveryLatitude(12.9000)
                .deliveryLongitude(77.5000)
                .total(new BigDecimal("350.00"))
                .build();

        User riderUser = User.builder().id(UUID.randomUUID()).role(UserRole.RIDER).enabled(true).build();
        rider = Rider.builder()
                .id(UUID.randomUUID())
                .user(riderUser)
                .capacity(2)
                .activeOrders(0)
                .active(true)
                .build();
    }

    @Test
    void dispatchUsesRestaurantCoordinatesCreatesPendingOfferWithoutConsumingCapacity() {
        when(orderRepository.findById(readyOrder.getId())).thenReturn(Optional.of(readyOrder));
        when(orderRepository.findByIdForUpdate(readyOrder.getId())).thenReturn(Optional.of(readyOrder));
        when(dispatchOfferRepository.existsByOrderIdAndStatus(readyOrder.getId(), OfferStatus.PENDING)).thenReturn(false);
        when(dispatchOfferRepository.findByOrderId(readyOrder.getId())).thenReturn(List.of());
        when(dispatchOfferRepository.findMaxAttemptNumberByOrderId(readyOrder.getId())).thenReturn(0);
        when(riderSearchService.findNearbyEligibleRiders(12.9719, 77.6412, 3.0, 50))
                .thenReturn(List.of(new NearbyRiderResponse(rider.getId(), 420.0, 2)));
        when(riderRepository.findByIdForUpdate(rider.getId())).thenReturn(Optional.of(rider));

        dispatchService.processDispatch(new DispatchEvent(
                DispatchEvent.TYPE_DISPATCH_ORDER, readyOrder.getId(), null, 3.0, 0, 1, Instant.now()
        ));

        verify(riderSearchService).findNearbyEligibleRiders(12.9719, 77.6412, 3.0, 50);
        assertEquals(DispatchStatus.OFFER_PENDING, readyOrder.getDispatchStatus());
        assertNull(readyOrder.getAssignedRider());
        assertEquals(0, rider.getActiveOrders());

        ArgumentCaptor<DispatchOffer> offerCaptor = ArgumentCaptor.forClass(DispatchOffer.class);
        verify(dispatchOfferRepository).save(offerCaptor.capture());
        assertEquals(OfferStatus.PENDING, offerCaptor.getValue().getStatus());
        assertEquals(1, offerCaptor.getValue().getAttemptNumber());
        assertTrue(offerCaptor.getValue().getExpiresAt().isAfter(Instant.now()));

        ArgumentCaptor<OutboxEvent> outboxCaptor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxEventRepository).save(outboxCaptor.capture());
        assertEquals(DispatchEvent.TYPE_DISPATCH_EXPIRY, outboxCaptor.getValue().getEventType());
    }

    @Test
    void cancelledAssignedAndExistingPendingOrdersAreIgnored() {
        readyOrder.setStatus(OrderStatus.CANCELLED);
        when(orderRepository.findById(readyOrder.getId())).thenReturn(Optional.of(readyOrder));
        dispatchService.processDispatch(new DispatchEvent(
                DispatchEvent.TYPE_DISPATCH_ORDER, readyOrder.getId(), null, 3.0, 0, 1, Instant.now()
        ));
        verifyNoInteractions(riderSearchService, dispatchOfferRepository);

        readyOrder.setStatus(OrderStatus.READY);
        readyOrder.setAssignedRider(rider);
        dispatchService.processDispatch(new DispatchEvent(
                DispatchEvent.TYPE_DISPATCH_ORDER, readyOrder.getId(), null, 3.0, 0, 1, Instant.now()
        ));
        verifyNoInteractions(riderSearchService);

        readyOrder.setAssignedRider(null);
        when(dispatchOfferRepository.existsByOrderIdAndStatus(readyOrder.getId(), OfferStatus.PENDING)).thenReturn(true);
        dispatchService.processDispatch(new DispatchEvent(
                DispatchEvent.TYPE_DISPATCH_ORDER, readyOrder.getId(), null, 3.0, 0, 1, Instant.now()
        ));
        verifyNoInteractions(riderSearchService);
    }

    @Test
    void concurrentDuplicateOfferConstraintViolationIsHandledHarmlessly() {
        when(orderRepository.findById(readyOrder.getId())).thenReturn(Optional.of(readyOrder));
        when(orderRepository.findByIdForUpdate(readyOrder.getId())).thenReturn(Optional.of(readyOrder));
        when(dispatchOfferRepository.existsByOrderIdAndStatus(readyOrder.getId(), OfferStatus.PENDING))
                .thenReturn(false, false, true);
        when(dispatchOfferRepository.findByOrderId(readyOrder.getId())).thenReturn(List.of());
        when(riderSearchService.findNearbyEligibleRiders(anyDouble(), anyDouble(), anyDouble(), anyInt()))
                .thenReturn(List.of(new NearbyRiderResponse(rider.getId(), 100.0, 2)));
        when(riderRepository.findByIdForUpdate(rider.getId())).thenReturn(Optional.of(rider));
        when(dispatchOfferRepository.save(any(DispatchOffer.class)))
                .thenThrow(new DataIntegrityViolationException("uk_dispatch_offer_pending_order"));

        assertDoesNotThrow(() -> dispatchService.processDispatch(new DispatchEvent(
                DispatchEvent.TYPE_DISPATCH_ORDER, readyOrder.getId(), null, 3.0, 0, 1, Instant.now()
        )));
    }

    @Test
    void unexpectedDataIntegrityViolationIsPropagated() {
        when(orderRepository.findById(readyOrder.getId())).thenReturn(Optional.of(readyOrder));
        when(orderRepository.findByIdForUpdate(readyOrder.getId())).thenReturn(Optional.of(readyOrder));
        when(dispatchOfferRepository.existsByOrderIdAndStatus(readyOrder.getId(), OfferStatus.PENDING)).thenReturn(false);
        when(dispatchOfferRepository.findByOrderId(readyOrder.getId())).thenReturn(List.of());
        when(outboxEventRepository.existsByAggregateIdAndEventTypeAndGeneration(
                readyOrder.getId(), DispatchEvent.TYPE_DISPATCH_ORDER, 2)).thenReturn(false);
        when(riderSearchService.findNearbyEligibleRiders(anyDouble(), anyDouble(), anyDouble(), anyInt()))
                .thenReturn(List.of(new NearbyRiderResponse(rider.getId(), 100.0, 2)));
        when(riderRepository.findByIdForUpdate(rider.getId())).thenReturn(Optional.of(rider));
        when(dispatchOfferRepository.save(any(DispatchOffer.class)))
                .thenThrow(new DataIntegrityViolationException("unexpected FK failure"));

        assertThrows(DataIntegrityViolationException.class, () -> dispatchService.processDispatch(new DispatchEvent(
                DispatchEvent.TYPE_DISPATCH_ORDER, readyOrder.getId(), null, 3.0, 0, 1, Instant.now()
        )));
    }

    @Test
    void retrySucceedsEvenWhilePredecessorEventIsStillUnpublished() {
        // Simulates OutboxPublisher delaying publication bookkeeping by 2s:
        // generation 1 is still unpublished when worker processes generation 1 with no riders.
        when(orderRepository.findById(readyOrder.getId())).thenReturn(Optional.of(readyOrder));
        when(orderRepository.findByIdForUpdate(readyOrder.getId())).thenReturn(Optional.of(readyOrder));
        when(dispatchOfferRepository.existsByOrderIdAndStatus(readyOrder.getId(), OfferStatus.PENDING)).thenReturn(false);
        when(dispatchOfferRepository.findByOrderId(readyOrder.getId())).thenReturn(List.of());
        when(riderSearchService.findNearbyEligibleRiders(12.9719, 77.6412, 3.0, 50))
                .thenReturn(List.of());

        dispatchService.processDispatch(new DispatchEvent(
                DispatchEvent.TYPE_DISPATCH_ORDER, readyOrder.getId(), null, 3.0, 0, 1, Instant.now()
        ));

        assertEquals(2, readyOrder.getDispatchGeneration());
        ArgumentCaptor<OutboxEvent> captor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxEventRepository).save(captor.capture());
        assertEquals(2, captor.getValue().getGeneration());
        assertEquals(DispatchEvent.TYPE_DISPATCH_ORDER, captor.getValue().getEventType());
        assertTrue(captor.getValue().getPayload().contains("\"generation\":2"));
    }

    @Test
    void concurrentNoRiderDispatchForSameGenerationCreatesOnlyOneRetry() throws Exception {
        AtomicInteger savedRetries = new AtomicInteger(0);
        Object rowLock = new Object();

        when(orderRepository.findById(readyOrder.getId())).thenReturn(Optional.of(readyOrder));
        when(orderRepository.findByIdForUpdate(readyOrder.getId())).thenReturn(Optional.of(readyOrder));
        when(dispatchOfferRepository.existsByOrderIdAndStatus(readyOrder.getId(), OfferStatus.PENDING)).thenReturn(false);
        when(dispatchOfferRepository.findByOrderId(readyOrder.getId())).thenReturn(List.of());
        when(riderSearchService.findNearbyEligibleRiders(anyDouble(), anyDouble(), anyDouble(), anyInt()))
                .thenReturn(List.of());
        when(outboxEventRepository.save(any(OutboxEvent.class))).thenAnswer(inv -> {
            savedRetries.incrementAndGet();
            return inv.getArgument(0);
        });

        int threads = 10;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);

        for (int i = 0; i < threads; i++) {
            pool.submit(() -> {
                try {
                    start.await();
                    synchronized (rowLock) {
                        dispatchService.processDispatch(new DispatchEvent(
                                DispatchEvent.TYPE_DISPATCH_ORDER, readyOrder.getId(), null, 3.0, 0, 1, Instant.now()
                        ));
                    }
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

        assertEquals(1, savedRetries.get());
        assertEquals(2, readyOrder.getDispatchGeneration());
    }

    @Test
    void noEligibleRiderKeepsOrderSearchingAndSchedulesEscalatedRetry() {
        when(orderRepository.findById(readyOrder.getId())).thenReturn(Optional.of(readyOrder));
        when(orderRepository.findByIdForUpdate(readyOrder.getId())).thenReturn(Optional.of(readyOrder));
        when(dispatchOfferRepository.existsByOrderIdAndStatus(readyOrder.getId(), OfferStatus.PENDING)).thenReturn(false);
        when(dispatchOfferRepository.findByOrderId(readyOrder.getId())).thenReturn(List.of());
        when(riderSearchService.findNearbyEligibleRiders(12.9719, 77.6412, 3.0, 50))
                .thenReturn(List.of());

        dispatchService.processDispatch(new DispatchEvent(
                DispatchEvent.TYPE_DISPATCH_ORDER, readyOrder.getId(), null, 3.0, 0, 1, Instant.now()
        ));

        assertEquals(OrderStatus.READY, readyOrder.getStatus());
        assertEquals(DispatchStatus.SEARCHING, readyOrder.getDispatchStatus());
        ArgumentCaptor<OutboxEvent> outboxCaptor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxEventRepository).save(outboxCaptor.capture());
        assertEquals(DispatchEvent.TYPE_DISPATCH_ORDER, outboxCaptor.getValue().getEventType());
        assertTrue(outboxCaptor.getValue().getPayload().contains("5.0"));
        assertTrue(outboxCaptor.getValue().getNextAttemptAt().isAfter(Instant.now()));
    }

    @Test
    void expiredOfferTriggersNextSearchAndAcceptedOfferIsUntouched() {
        DispatchOffer expiredOffer = DispatchOffer.builder()
                .id(UUID.randomUUID())
                .order(readyOrder)
                .rider(rider)
                .status(OfferStatus.PENDING)
                .expiresAt(Instant.now().minusSeconds(2))
                .build();
        when(dispatchOfferRepository.findById(expiredOffer.getId())).thenReturn(Optional.of(expiredOffer));
        when(orderRepository.findByIdForUpdate(readyOrder.getId())).thenReturn(Optional.of(readyOrder));
        when(dispatchOfferRepository.findByIdForUpdate(expiredOffer.getId())).thenReturn(Optional.of(expiredOffer));

        dispatchService.processExpiry(expiredOffer.getId());

        assertEquals(OfferStatus.EXPIRED, expiredOffer.getStatus());
        assertNotNull(expiredOffer.getRespondedAt());
        assertEquals(DispatchStatus.SEARCHING, readyOrder.getDispatchStatus());
        assertEquals(2, readyOrder.getDispatchGeneration());
        verify(outboxEventRepository).save(any(OutboxEvent.class));

        expiredOffer.setStatus(OfferStatus.ACCEPTED);
        reset(outboxEventRepository);
        dispatchService.processExpiry(expiredOffer.getId());
        assertEquals(OfferStatus.ACCEPTED, expiredOffer.getStatus());
        verifyNoInteractions(outboxEventRepository);
    }

    @Test
    void earlyExpiryReschedulesWithoutExpiringOffer() {
        Instant futureExpiry = Instant.now().plusSeconds(20);
        DispatchOffer offer = DispatchOffer.builder()
                .id(UUID.randomUUID())
                .order(readyOrder)
                .rider(rider)
                .status(OfferStatus.PENDING)
                .expiresAt(futureExpiry)
                .build();
        when(dispatchOfferRepository.findById(offer.getId())).thenReturn(Optional.of(offer));
        when(orderRepository.findByIdForUpdate(readyOrder.getId())).thenReturn(Optional.of(readyOrder));
        when(dispatchOfferRepository.findByIdForUpdate(offer.getId())).thenReturn(Optional.of(offer));

        dispatchService.processExpiry(offer.getId());

        assertEquals(OfferStatus.PENDING, offer.getStatus());
        ArgumentCaptor<OutboxEvent> captor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxEventRepository).save(captor.capture());
        assertEquals(futureExpiry, captor.getValue().getNextAttemptAt());
    }
}
