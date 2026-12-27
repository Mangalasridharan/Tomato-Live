package com.tomato_live.backend.integration;

import com.tomato_live.backend.dto.DispatchEvent;
import com.tomato_live.backend.models.DispatchOffer;
import com.tomato_live.backend.models.OfferStatus;
import com.tomato_live.backend.models.Order;
import com.tomato_live.backend.models.Restaurant;
import com.tomato_live.backend.models.Rider;
import com.tomato_live.backend.services.DispatchService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.geo.Point;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class DispatchConcurrencyIntegrationTest extends AbstractDispatchIntegrationTest {

    @Autowired private DispatchService dispatchService;

    @Test
    void scenario1_duplicateDispatchMessagesCreateSinglePendingOffer() throws Exception {
        for (int round = 0; round < 3; round++) {
            Restaurant restaurant = createRestaurant(12.9716, 77.5946);
            Rider rider = createRider(2, true, true);
            seedRiderLocation(rider, 12.9720, 77.5950);
            Order order = createReadyOrder(restaurant, 1);

            DispatchEvent duplicateEvent = new DispatchEvent(
                    DispatchEvent.TYPE_DISPATCH_ORDER,
                    order.getId(),
                    null,
                    3.0,
                    0,
                    1,
                    Instant.now()
            );

            int threads = 10;
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> futures = new ArrayList<>(threads);
            try {
                for (int i = 0; i < threads; i++) {
                    futures.add(pool.submit(() -> {
                        ready.countDown();
                        try {
                            start.await();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new RuntimeException(e);
                        }
                        dispatchService.processDispatch(duplicateEvent);
                    }));
                }

                assertTrue(ready.await(5, TimeUnit.SECONDS));
                start.countDown();
                for (Future<?> future : futures) {
                    future.get(15, TimeUnit.SECONDS);
                }
            } finally {
                pool.shutdownNow();
                pool.awaitTermination(5, TimeUnit.SECONDS);
            }

            List<DispatchOffer> pending = dispatchOfferRepository.findByOrderIdAndStatus(order.getId(), OfferStatus.PENDING);
            assertEquals(1, pending.size(), "Round " + round + ": expected exactly 1 pending offer");

            Order refreshedOrder = orderRepository.findById(order.getId()).orElseThrow();
            assertNull(refreshedOrder.getAssignedRider(), "Dispatch offer creation must not assign rider");

            Rider refreshedRider = riderRepository.findById(rider.getId()).orElseThrow();
            assertEquals(0, refreshedRider.getActiveOrders(), "Dispatch offer creation must not consume rider capacity");

            assertAllDatabaseInvariants();
        }
    }

    @Test
    void scenario8_duplicateExpirationMessagesProduceSingleExpiryAndGeneration() throws Exception {
        Restaurant restaurant = createRestaurant(12.9716, 77.5946);
        Rider rider = createRider(2, true, true);
        Order order = createReadyOrder(restaurant, 1);
        DispatchOffer offer = createPendingOffer(order, rider, 1, Instant.now().minusSeconds(2));

        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>(threads);
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException(e);
                    }
                    dispatchService.processExpiry(offer.getId());
                }));
            }

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            for (Future<?> future : futures) {
                future.get(15, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(5, TimeUnit.SECONDS);
        }

        DispatchOffer refreshedOffer = dispatchOfferRepository.findById(offer.getId()).orElseThrow();
        assertEquals(OfferStatus.EXPIRED, refreshedOffer.getStatus());

        Order refreshedOrder = orderRepository.findById(order.getId()).orElseThrow();
        assertEquals(2, refreshedOrder.getDispatchGeneration(), "Generation must advance exactly once");

        Integer successorEvents = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM outbox_events
                WHERE aggregate_id = ? AND event_type = 'DISPATCH_ORDER' AND generation = 2
                """, Integer.class, order.getId());
        assertEquals(1, successorEvents, "Exactly one successor DISPATCH_ORDER outbox event must exist");

        Integer totalSuccessors = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM outbox_events
                WHERE aggregate_id = ? AND event_type = 'DISPATCH_ORDER'
                """, Integer.class, order.getId());
        assertEquals(1, totalSuccessors, "No duplicate successor dispatch events allowed");

        assertAllDatabaseInvariants();
    }

    @Test
    void scenario10_staleOfflineInactiveDisabledAndFullRidersAreSkipped() {
        Restaurant restaurant = createRestaurant(12.9716, 77.5946);

        // 1. Closest: offline (GEO only, no presence key)
        Rider offlineRider = createRider(2, true, true);
        stringRedisTemplate.opsForGeo().add(
                com.tomato_live.backend.services.RiderLocationService.RIDERS_GEO_KEY,
                new Point(77.5947, 12.9717),
                offlineRider.getId().toString()
        );

        // 2. Second closest: inactive rider profile
        Rider inactiveRider = createRider(2, false, true);
        seedRiderLocation(inactiveRider, 12.9718, 77.5948);

        // 3. Third closest: disabled user
        Rider disabledRider = createRider(2, true, false);
        seedRiderLocation(disabledRider, 12.9719, 77.5949);

        // 4. Fourth closest: full capacity
        Rider fullRider = createRider(1, true, true);
        fullRider.setActiveOrders(1);
        riderRepository.saveAndFlush(fullRider);
        seedRiderLocation(fullRider, 12.9720, 77.5950);

        // 5. Farthest inside radius: eligible
        Rider eligibleRider = createRider(2, true, true);
        seedRiderLocation(eligibleRider, 12.9740, 77.5970);

        Order order = createReadyOrder(restaurant, 1);
        dispatchService.processDispatch(new DispatchEvent(
                DispatchEvent.TYPE_DISPATCH_ORDER, order.getId(), null, 3.0, 0, 1, Instant.now()
        ));

        List<DispatchOffer> pending = dispatchOfferRepository.findByOrderIdAndStatus(order.getId(), OfferStatus.PENDING);
        assertEquals(1, pending.size());
        UUID selectedRiderId = pending.get(0).getRider().getId();
        assertEquals(eligibleRider.getId(), selectedRiderId, "Must skip offline, inactive, disabled, and full riders");

        // Keep fullRider active_orders invariant consistent for @AfterEach by attaching a real READY order
        Order existingActiveOrder = createReadyOrder(restaurant, 1);
        existingActiveOrder.setAssignedRider(fullRider);
        orderRepository.saveAndFlush(existingActiveOrder);

        assertAllDatabaseInvariants();
    }

    @Test
    void scenario13_concurrentOfferCreationRespectsEffectivePendingCapacity() throws Exception {
        Restaurant restaurant = createRestaurant(12.9716, 77.5946);
        Rider rider = createRider(2, true, true);
        seedRiderLocation(rider, 12.9720, 77.5950);

        int orderCount = 6;
        List<Order> orders = new ArrayList<>();
        for (int i = 0; i < orderCount; i++) {
            orders.add(createReadyOrder(restaurant, 1));
        }

        ExecutorService pool = Executors.newFixedThreadPool(orderCount);
        CountDownLatch ready = new CountDownLatch(orderCount);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>(orderCount);
        try {
            for (Order order : orders) {
                DispatchEvent event = new DispatchEvent(
                        DispatchEvent.TYPE_DISPATCH_ORDER, order.getId(), null, 3.0, 0, 1, Instant.now()
                );
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException(e);
                    }
                    dispatchService.processDispatch(event);
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            for (Future<?> f : futures) {
                f.get(15, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(5, TimeUnit.SECONDS);
        }

        Integer unexpiredPending = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM dispatch_offers
                WHERE rider_id = ? AND status = 'PENDING' AND expires_at > NOW()
                """, Integer.class, rider.getId());
        assertEquals(2, unexpiredPending, "Rider with capacity 2 must receive at most 2 unexpired pending offers");
        assertEquals(0, riderRepository.findById(rider.getId()).orElseThrow().getActiveOrders(),
                "Pending offer creation must not increment activeOrders");

        assertAllDatabaseInvariants();
    }

    @Test
    void scenario14_expiredOfferFreesEffectiveCapacitySlot() {
        Restaurant restaurant = createRestaurant(12.9716, 77.5946);
        Rider rider = createRider(1, true, true);
        seedRiderLocation(rider, 12.9720, 77.5950);

        Order oldOrder = createReadyOrder(restaurant, 1);
        createPendingOffer(oldOrder, rider, 1, Instant.now().minusSeconds(5)); // already expired

        Order freshOrder = createReadyOrder(restaurant, 1);
        dispatchService.processDispatch(new DispatchEvent(
                DispatchEvent.TYPE_DISPATCH_ORDER, freshOrder.getId(), null, 3.0, 0, 1, Instant.now()
        ));

        assertEquals(1, dispatchOfferRepository.countByOrderIdAndStatus(freshOrder.getId(), OfferStatus.PENDING),
                "Expired offer must not consume effective dispatch capacity");
        assertAllDatabaseInvariants();
    }
}
