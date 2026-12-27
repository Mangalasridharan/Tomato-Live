package com.tomato_live.backend.integration;

import com.tomato_live.backend.dto.UpdateOrderStatusRequest;
import com.tomato_live.backend.models.DispatchOffer;
import com.tomato_live.backend.models.DispatchStatus;
import com.tomato_live.backend.models.OfferStatus;
import com.tomato_live.backend.models.Order;
import com.tomato_live.backend.models.OrderStatus;
import com.tomato_live.backend.models.Restaurant;
import com.tomato_live.backend.models.Rider;
import com.tomato_live.backend.models.User;
import com.tomato_live.backend.models.UserRole;
import com.tomato_live.backend.services.DispatchOfferService;
import com.tomato_live.backend.services.DispatchOfferService.OfferConflictException;
import com.tomato_live.backend.services.DispatchService;
import com.tomato_live.backend.services.OrderService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class DispatchOfferConcurrencyIntegrationTest extends AbstractDispatchIntegrationTest {

    @Autowired private DispatchOfferService dispatchOfferService;
    @Autowired private DispatchService dispatchService;
    @Autowired private OrderService orderService;
    @Autowired private PlatformTransactionManager transactionManager;

    private static void awaitAll(List<Future<?>> futures, long timeoutSeconds) throws Exception {
        for (Future<?> future : futures) {
            future.get(timeoutSeconds, TimeUnit.SECONDS);
        }
    }

    private static void shutdownQuietly(ExecutorService pool) throws InterruptedException {
        pool.shutdownNow();
        pool.awaitTermination(5, TimeUnit.SECONDS);
    }

    @Test
    void scenario2_twentyConcurrentAcceptAttemptsOnSingleOffer() throws Exception {
        for (int round = 0; round < 3; round++) {
            Restaurant restaurant = createRestaurant(12.9716, 77.5946);
            Rider rider = createRider(2, true, true);
            seedRiderLocation(rider, 12.9720, 77.5950);
            Order order = createReadyOrder(restaurant, 1);
            DispatchOffer offer = createPendingOffer(order, rider, 1, Instant.now().plusSeconds(30));

            int threads = 20;
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch start = new CountDownLatch(1);
            AtomicInteger accepted = new AtomicInteger();
            AtomicInteger conflicts = new AtomicInteger();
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
                        try {
                            dispatchOfferService.acceptOffer(rider.getId(), offer.getId(), rider.getUser());
                            accepted.incrementAndGet();
                        } catch (OfferConflictException ex) {
                            conflicts.incrementAndGet();
                        }
                    }));
                }

                assertTrue(ready.await(5, TimeUnit.SECONDS));
                start.countDown();
                awaitAll(futures, 20);
            } finally {
                shutdownQuietly(pool);
            }

            assertEquals(1, accepted.get(), "Round " + round + ": exactly 1 accept must succeed");
            assertEquals(threads - 1, conflicts.get(), "Round " + round + ": remaining attempts must return conflict");

            Rider refreshedRider = riderRepository.findById(rider.getId()).orElseThrow();
            assertEquals(1, refreshedRider.getActiveOrders());
            assertAllDatabaseInvariants();
        }
    }

    @Test
    void scenario3_lastAvailableCapacityCompetedByFiveOrders() throws Exception {
        for (int round = 0; round < 3; round++) {
            Restaurant restaurant = createRestaurant(12.9716, 77.5946);
            Rider rider = createRider(1, true, true);
            seedRiderLocation(rider, 12.9720, 77.5950);

            int orderCount = 5;
            List<Order> orders = new ArrayList<>();
            List<DispatchOffer> offers = new ArrayList<>();
            for (int i = 0; i < orderCount; i++) {
                Order order = createReadyOrder(restaurant, 1);
                orders.add(order);
                offers.add(createPendingOffer(order, rider, 1, Instant.now().plusSeconds(30)));
            }

            ExecutorService pool = Executors.newFixedThreadPool(orderCount);
            CountDownLatch ready = new CountDownLatch(orderCount);
            CountDownLatch start = new CountDownLatch(1);
            AtomicInteger accepted = new AtomicInteger();
            AtomicInteger conflicts = new AtomicInteger();
            List<Future<?>> futures = new ArrayList<>(orderCount);
            try {
                for (DispatchOffer offer : offers) {
                    futures.add(pool.submit(() -> {
                        ready.countDown();
                        try {
                            start.await();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new RuntimeException(e);
                        }
                        try {
                            dispatchOfferService.acceptOffer(rider.getId(), offer.getId(), rider.getUser());
                            accepted.incrementAndGet();
                        } catch (OfferConflictException ex) {
                            conflicts.incrementAndGet();
                        }
                    }));
                }

                assertTrue(ready.await(5, TimeUnit.SECONDS));
                start.countDown();
                awaitAll(futures, 20);
            } finally {
                shutdownQuietly(pool);
            }

            assertEquals(1, accepted.get(), "Round " + round + ": only 1 order may take last slot");
            assertEquals(orderCount - 1, conflicts.get());

            Rider refreshedRider = riderRepository.findById(rider.getId()).orElseThrow();
            assertEquals(1, refreshedRider.getActiveOrders());

            long searchingOthers = orders.stream()
                    .map(o -> orderRepository.findById(o.getId()).orElseThrow())
                    .filter(o -> o.getAssignedRider() == null && o.getDispatchStatus() == DispatchStatus.SEARCHING)
                    .count();
            assertEquals(orderCount - 1, searchingOthers, "Unassigned orders must be marked SEARCHING for redispatch");

            assertAllDatabaseInvariants();
        }
    }

    @Test
    void scenario4_multipleRiderCapacityNeverExceedsTwo() throws Exception {
        Restaurant restaurant = createRestaurant(12.9716, 77.5946);
        Rider rider = createRider(2, true, true);
        seedRiderLocation(rider, 12.9720, 77.5950);

        int orderCount = 6;
        List<DispatchOffer> offers = new ArrayList<>();
        for (int i = 0; i < orderCount; i++) {
            Order order = createReadyOrder(restaurant, 1);
            offers.add(createPendingOffer(order, rider, 1, Instant.now().plusSeconds(30)));
        }

        ExecutorService pool = Executors.newFixedThreadPool(orderCount);
        CountDownLatch ready = new CountDownLatch(orderCount);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger accepted = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>(orderCount);
        try {
            for (DispatchOffer offer : offers) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException(e);
                    }
                    try {
                        dispatchOfferService.acceptOffer(rider.getId(), offer.getId(), rider.getUser());
                        accepted.incrementAndGet();
                    } catch (OfferConflictException ex) {
                        conflicts.incrementAndGet();
                    }
                }));
            }

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            awaitAll(futures, 20);
        } finally {
            shutdownQuietly(pool);
        }

        assertEquals(2, accepted.get());
        assertEquals(orderCount - 2, conflicts.get());
        assertEquals(2, riderRepository.findById(rider.getId()).orElseThrow().getActiveOrders());
        assertAllDatabaseInvariants();
    }

    @Test
    void scenario5_expiryVersusAcceptanceBothBoundaries() throws Exception {
        // Boundary A: Offer already expired when acceptance races with processExpiry
        Restaurant restaurant = createRestaurant(12.9716, 77.5946);
        Rider rider = createRider(2, true, true);
        seedRiderLocation(rider, 12.9720, 77.5950);
        Order expiredOrder = createReadyOrder(restaurant, 1);
        DispatchOffer expiredOffer = createPendingOffer(expiredOrder, rider, 1, Instant.now().minusSeconds(1));

        ExecutorService poolA = Executors.newFixedThreadPool(2);
        CountDownLatch startA = new CountDownLatch(1);
        AtomicInteger acceptedA = new AtomicInteger();
        try {
            List<Future<?>> futuresA = List.of(
                    poolA.submit(() -> {
                        try {
                            startA.await();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new RuntimeException(e);
                        }
                        try {
                            dispatchOfferService.acceptOffer(rider.getId(), expiredOffer.getId(), rider.getUser());
                            acceptedA.incrementAndGet();
                        } catch (OfferConflictException ignored) {
                        }
                    }),
                    poolA.submit(() -> {
                        try {
                            startA.await();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new RuntimeException(e);
                        }
                        dispatchService.processExpiry(expiredOffer.getId());
                    })
            );
            startA.countDown();
            awaitAll(futuresA, 15);
        } finally {
            shutdownQuietly(poolA);
        }

        assertEquals(0, acceptedA.get(), "Expired offer must never be accepted");
        assertEquals(OfferStatus.EXPIRED, dispatchOfferRepository.findById(expiredOffer.getId()).orElseThrow().getStatus());
        assertEquals(0, riderRepository.findById(rider.getId()).orElseThrow().getActiveOrders());

        // Boundary B: Offer expires ~350ms after start while acceptance races with expiry check
        Order boundaryOrder = createReadyOrder(restaurant, 1);
        DispatchOffer boundaryOffer = createPendingOffer(boundaryOrder, rider, 1, Instant.now().plusMillis(350));

        ExecutorService poolB = Executors.newFixedThreadPool(2);
        CountDownLatch startB = new CountDownLatch(1);
        AtomicInteger acceptedB = new AtomicInteger();
        try {
            List<Future<?>> futuresB = List.of(
                    poolB.submit(() -> {
                        try {
                            startB.await();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new RuntimeException(e);
                        }
                        try {
                            dispatchOfferService.acceptOffer(rider.getId(), boundaryOffer.getId(), rider.getUser());
                            acceptedB.incrementAndGet();
                        } catch (OfferConflictException ignored) {
                        }
                    }),
                    poolB.submit(() -> {
                        try {
                            startB.await();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new RuntimeException(e);
                        }
                        dispatchService.processExpiry(boundaryOffer.getId());
                    })
            );
            startB.countDown();
            awaitAll(futuresB, 15);
        } finally {
            shutdownQuietly(poolB);
        }

        DispatchOffer refreshedBoundary = dispatchOfferRepository.findById(boundaryOffer.getId()).orElseThrow();
        if (acceptedB.get() == 1) {
            assertEquals(OfferStatus.ACCEPTED, refreshedBoundary.getStatus());
            assertEquals(1, riderRepository.findById(rider.getId()).orElseThrow().getActiveOrders());
            // Subsequent expiry call must be a no-op on ACCEPTED offer
            dispatchService.processExpiry(boundaryOffer.getId());
            assertEquals(OfferStatus.ACCEPTED, dispatchOfferRepository.findById(boundaryOffer.getId()).orElseThrow().getStatus());
        } else {
            assertNotEquals(OfferStatus.ACCEPTED, refreshedBoundary.getStatus());
            assertEquals(0, riderRepository.findById(rider.getId()).orElseThrow().getActiveOrders());
        }

        assertAllDatabaseInvariants();
    }

    @Test
    void scenario6_cancellationVersusAssignment() throws Exception {
        for (int round = 0; round < 3; round++) {
            Restaurant restaurant = createRestaurant(12.9716, 77.5946);
            Rider rider = createRider(2, true, true);
            User admin = createUser(UserRole.ADMIN, true);
            seedRiderLocation(rider, 12.9720, 77.5950);
            Order order = createReadyOrder(restaurant, 1);
            DispatchOffer offer = createPendingOffer(order, rider, 1, Instant.now().plusSeconds(30));

            ExecutorService pool = Executors.newFixedThreadPool(2);
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            try {
                List<Future<?>> futures = List.of(
                        pool.submit(() -> {
                            ready.countDown();
                            try {
                                start.await();
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                throw new RuntimeException(e);
                            }
                            try {
                                dispatchOfferService.acceptOffer(rider.getId(), offer.getId(), rider.getUser());
                            } catch (OfferConflictException ignored) {
                            }
                        }),
                        pool.submit(() -> {
                            ready.countDown();
                            try {
                                start.await();
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                throw new RuntimeException(e);
                            }
                            orderService.updateOrderStatus(order.getId(), new UpdateOrderStatusRequest(OrderStatus.CANCELLED), admin);
                        })
                );

                assertTrue(ready.await(5, TimeUnit.SECONDS));
                start.countDown();
                awaitAll(futures, 15);
            } finally {
                shutdownQuietly(pool);
            }

            Order refreshedOrder = orderRepository.findById(order.getId()).orElseThrow();
            assertEquals(OrderStatus.CANCELLED, refreshedOrder.getStatus());
            assertEquals(DispatchStatus.CANCELLED, refreshedOrder.getDispatchStatus());
            assertEquals(0, riderRepository.findById(rider.getId()).orElseThrow().getActiveOrders());
            assertEquals(0, dispatchOfferRepository.findByOrderIdAndStatus(order.getId(), OfferStatus.PENDING).size());

            assertAllDatabaseInvariants();
        }
    }

    @Test
    void scenario7_duplicateDeliveryCompletionReleasesCapacityOnce() throws Exception {
        Restaurant restaurant = createRestaurant(12.9716, 77.5946);
        Rider rider = createRider(2, true, true);
        Order order = createReadyOrder(restaurant, 1);
        order.setAssignedRider(rider);
        order.setDispatchStatus(DispatchStatus.ASSIGNED);
        order.setStatus(OrderStatus.PICKED_UP);
        order.setPickedUpAt(Instant.now());
        orderRepository.saveAndFlush(order);

        rider.setActiveOrders(1);
        riderRepository.saveAndFlush(rider);

        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger succeeded = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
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
                    try {
                        orderService.updateOrderStatus(order.getId(), new UpdateOrderStatusRequest(OrderStatus.DELIVERED), rider.getUser());
                        succeeded.incrementAndGet();
                    } catch (OrderService.InvalidTransitionException ex) {
                        rejected.incrementAndGet();
                    }
                }));
            }

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            awaitAll(futures, 20);
        } finally {
            shutdownQuietly(pool);
        }

        assertEquals(1, succeeded.get(), "Exactly one delivery completion must succeed");
        assertEquals(threads - 1, rejected.get(), "Duplicate completions must be rejected");

        assertEquals(OrderStatus.DELIVERED, orderRepository.findById(order.getId()).orElseThrow().getStatus());
        assertEquals(0, riderRepository.findById(rider.getId()).orElseThrow().getActiveOrders());
        assertAllDatabaseInvariants();
    }

    /**
     * Deterministic lock-wait expiration test:
     * Transaction A acquires the authoritative Order row lock while the offer is still valid,
     * holds it while Transaction B starts acceptOffer(...) and visibly waits in PostgreSQL
     * (verified via pg_stat_activity wait_event_type = 'Lock'), and releases ONLY AFTER expiresAt.
     */
    @Test
    void scenario5b_acceptanceWaitsOnDbLockUntilAfterExpiry() throws Exception {
        Restaurant restaurant = createRestaurant(12.9716, 77.5946);
        Rider rider = createRider(2, true, true);
        seedRiderLocation(rider, 12.9720, 77.5950);
        Order order = createReadyOrder(restaurant, 1);
        Instant expiresAt = Instant.now().plusMillis(1500);
        DispatchOffer offer = createPendingOffer(order, rider, 1, expiresAt);

        TransactionTemplate txA = new TransactionTemplate(transactionManager);
        txA.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        CountDownLatch lockAcquired = new CountDownLatch(1);
        CountDownLatch releaseTxA = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            // Transaction A: hold FOR UPDATE lock on orders row past offer expiry
            Future<?> holderFuture = pool.submit(() -> txA.executeWithoutResult(status -> {
                orderRepository.findByIdForUpdate(order.getId()).orElseThrow();
                lockAcquired.countDown();
                try {
                    if (!releaseTxA.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Timed out waiting to release holder transaction");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException(e);
                }
            }));

            assertTrue(lockAcquired.await(5, TimeUnit.SECONDS), "Transaction A must acquire Order lock");
            assertTrue(Instant.now().isBefore(expiresAt), "Offer must still be valid when Transaction B starts");

            // Transaction B: start acceptance while offer is valid
            Future<String> acceptFuture = pool.submit(() -> {
                try {
                    dispatchOfferService.acceptOffer(rider.getId(), offer.getId(), rider.getUser());
                    return "ACCEPTED";
                } catch (OfferConflictException ex) {
                    return "CONFLICT:" + ex.getMessage();
                }
            });

            // Deterministically verify in PostgreSQL that Transaction B is blocked waiting on a Lock
            boolean observedLockWait = false;
            Instant waitDeadline = Instant.now().plusSeconds(5);
            while (Instant.now().isBefore(waitDeadline)) {
                Integer waitingCount = jdbcTemplate.queryForObject("""
                        SELECT COUNT(*) FROM pg_stat_activity
                        WHERE datname = current_database()
                          AND state = 'active'
                          AND wait_event_type = 'Lock'
                          AND pid <> pg_backend_pid()
                        """, Integer.class);
                if (waitingCount != null && waitingCount > 0) {
                    observedLockWait = true;
                    break;
                }
                Thread.sleep(25);
            }
            assertTrue(observedLockWait, "Transaction B must visibly wait on PostgreSQL row lock");

            // Hold Transaction A until strictly AFTER offer.expiresAt
            long remainingMs = expiresAt.toEpochMilli() - Instant.now().toEpochMilli() + 200L;
            if (remainingMs > 0) {
                Thread.sleep(remainingMs);
            }
            assertFalse(Instant.now().isBefore(expiresAt), "Clock must be past expiresAt before releasing lock");

            // Release Transaction A so Transaction B proceeds into lock-protected expiry check
            releaseTxA.countDown();
            holderFuture.get(10, TimeUnit.SECONDS);

            String outcome = acceptFuture.get(10, TimeUnit.SECONDS);
            assertTrue(outcome.startsWith("CONFLICT:"), "Expected conflict after expiry, got: " + outcome);

            DispatchOffer refreshedOffer = dispatchOfferRepository.findById(offer.getId()).orElseThrow();
            assertEquals(OfferStatus.EXPIRED, refreshedOffer.getStatus(), "Offer must be marked EXPIRED");

            Order refreshedOrder = orderRepository.findById(order.getId()).orElseThrow();
            assertNull(refreshedOrder.getAssignedRider(), "Order must remain unassigned");
            assertEquals(DispatchStatus.SEARCHING, refreshedOrder.getDispatchStatus(), "Order must schedule redispatch");

            Rider refreshedRider = riderRepository.findById(rider.getId()).orElseThrow();
            assertEquals(0, refreshedRider.getActiveOrders(), "Rider activeOrders must remain unchanged");

            Integer successorOutbox = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*) FROM outbox_events
                    WHERE aggregate_id = ? AND event_type = 'DISPATCH_ORDER' AND generation = 2
                    """, Integer.class, order.getId());
            assertEquals(1, successorOutbox, "Retry outbox event must be created transactionally");

            assertAllDatabaseInvariants();
        } finally {
            releaseTxA.countDown();
            shutdownQuietly(pool);
        }
    }

    @Test
    void scenario11_twoConcurrentDeliveriesForSameRiderSucceedWithoutOptimisticLockFailure() throws Exception {
        for (int round = 0; round < 5; round++) {
            Restaurant restaurant = createRestaurant(12.9716, 77.5946);
            Rider rider = createRider(2, true, true);
            Order order1 = createReadyOrder(restaurant, 1);
            Order order2 = createReadyOrder(restaurant, 1);

            for (Order o : List.of(order1, order2)) {
                o.setAssignedRider(rider);
                o.setDispatchStatus(DispatchStatus.ASSIGNED);
                o.setStatus(OrderStatus.PICKED_UP);
                o.setPickedUpAt(Instant.now());
                orderRepository.saveAndFlush(o);
            }
            rider.setActiveOrders(2);
            riderRepository.saveAndFlush(rider);

            ExecutorService pool = Executors.newFixedThreadPool(2);
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            try {
                List<Future<?>> futures = List.of(
                        pool.submit(() -> {
                            ready.countDown();
                            try {
                                start.await();
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                throw new RuntimeException(e);
                            }
                            orderService.updateOrderStatus(order1.getId(), new UpdateOrderStatusRequest(OrderStatus.DELIVERED), rider.getUser());
                        }),
                        pool.submit(() -> {
                            ready.countDown();
                            try {
                                start.await();
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                throw new RuntimeException(e);
                            }
                            orderService.updateOrderStatus(order2.getId(), new UpdateOrderStatusRequest(OrderStatus.DELIVERED), rider.getUser());
                        })
                );
                assertTrue(ready.await(5, TimeUnit.SECONDS));
                start.countDown();
                awaitAll(futures, 15);
            } finally {
                shutdownQuietly(pool);
            }

            assertEquals(OrderStatus.DELIVERED, orderRepository.findById(order1.getId()).orElseThrow().getStatus());
            assertEquals(OrderStatus.DELIVERED, orderRepository.findById(order2.getId()).orElseThrow().getStatus());
            assertEquals(0, riderRepository.findById(rider.getId()).orElseThrow().getActiveOrders());
            assertAllDatabaseInvariants();
        }
    }

    @Test
    void scenario12_deliveryRacingWithNewOfferAcceptanceOnSameRider() throws Exception {
        for (int round = 0; round < 3; round++) {
            Restaurant restaurant = createRestaurant(12.9716, 77.5946);
            Rider rider = createRider(1, true, true);
            seedRiderLocation(rider, 12.9720, 77.5950);

            Order order1 = createReadyOrder(restaurant, 1);
            order1.setAssignedRider(rider);
            order1.setDispatchStatus(DispatchStatus.ASSIGNED);
            order1.setStatus(OrderStatus.PICKED_UP);
            order1.setPickedUpAt(Instant.now());
            orderRepository.saveAndFlush(order1);

            rider.setActiveOrders(1);
            riderRepository.saveAndFlush(rider);

            Order order2 = createReadyOrder(restaurant, 1);
            DispatchOffer offer2 = createPendingOffer(order2, rider, 1, Instant.now().plusSeconds(30));

            ExecutorService pool = Executors.newFixedThreadPool(2);
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            try {
                List<Future<?>> futures = List.of(
                        pool.submit(() -> {
                            ready.countDown();
                            try {
                                start.await();
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                throw new RuntimeException(e);
                            }
                            orderService.updateOrderStatus(order1.getId(), new UpdateOrderStatusRequest(OrderStatus.DELIVERED), rider.getUser());
                        }),
                        pool.submit(() -> {
                            ready.countDown();
                            try {
                                start.await();
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                throw new RuntimeException(e);
                            }
                            try {
                                dispatchOfferService.acceptOffer(rider.getId(), offer2.getId(), rider.getUser());
                            } catch (OfferConflictException ignored) {
                            }
                        })
                );
                assertTrue(ready.await(5, TimeUnit.SECONDS));
                start.countDown();
                awaitAll(futures, 15);
            } finally {
                shutdownQuietly(pool);
            }

            assertEquals(OrderStatus.DELIVERED, orderRepository.findById(order1.getId()).orElseThrow().getStatus());
            assertAllDatabaseInvariants();
        }
    }
}
