package com.tomato_live.backend.services;

import com.tomato_live.backend.dto.DispatchEvent;
import com.tomato_live.backend.dto.NearbyRiderResponse;
import com.tomato_live.backend.models.DispatchOffer;
import com.tomato_live.backend.models.DispatchStatus;
import com.tomato_live.backend.models.OfferStatus;
import com.tomato_live.backend.models.Order;
import com.tomato_live.backend.models.OrderStatus;
import com.tomato_live.backend.models.OutboxEvent;
import com.tomato_live.backend.models.Rider;
import com.tomato_live.backend.repositories.DispatchOfferRepository;
import com.tomato_live.backend.repositories.OrderRepository;
import com.tomato_live.backend.repositories.OutboxEventRepository;
import com.tomato_live.backend.repositories.RiderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
public class DispatchService {

    private static final Logger log = LoggerFactory.getLogger(DispatchService.class);
    private static final int INITIAL_CANDIDATE_SEARCH_LIMIT = 50;
    private static final int MAX_CANDIDATE_SEARCH_LIMIT = 1000;
    private static final int MAX_RETRY_BACKOFF_SECONDS = 60;

    private final OrderRepository orderRepository;
    private final RiderRepository riderRepository;
    private final DispatchOfferRepository dispatchOfferRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final RiderSearchService riderSearchService;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate writeTx;
    private final TransactionTemplate readTx;

    private final double initialRadiusKm;
    private final double expandedRadiusKm;
    private final double maxRadiusKm;
    private final long offerExpirySeconds;
    private final long retryBackoffSeconds;

    public DispatchService(
            OrderRepository orderRepository,
            RiderRepository riderRepository,
            DispatchOfferRepository dispatchOfferRepository,
            OutboxEventRepository outboxEventRepository,
            RiderSearchService riderSearchService,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager,
            @Value("${app.dispatch.initial-radius-km:3.0}") double initialRadiusKm,
            @Value("${app.dispatch.expanded-radius-km:5.0}") double expandedRadiusKm,
            @Value("${app.dispatch.max-radius-km:10.0}") double maxRadiusKm,
            @Value("${app.dispatch.offer-expiry-seconds:30}") long offerExpirySeconds,
            @Value("${app.dispatch.retry-backoff-seconds:5}") long retryBackoffSeconds
    ) {
        this.orderRepository = orderRepository;
        this.riderRepository = riderRepository;
        this.dispatchOfferRepository = dispatchOfferRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.riderSearchService = riderSearchService;
        this.objectMapper = objectMapper;
        this.initialRadiusKm = initialRadiusKm;
        this.expandedRadiusKm = expandedRadiusKm;
        this.maxRadiusKm = maxRadiusKm;
        this.offerExpirySeconds = offerExpirySeconds;
        this.retryBackoffSeconds = retryBackoffSeconds;

        this.writeTx = new TransactionTemplate(transactionManager);
        this.writeTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        this.readTx = new TransactionTemplate(transactionManager);
        this.readTx.setReadOnly(true);
        this.readTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Called INSIDE the caller's locked READY transaction so order state, generation,
     * and outbox event commit atomically.
     */
    public OutboxEvent recordOrderReadyOutbox(Order order) {
        int nextGen = order.getDispatchGeneration() + 1;
        order.setDispatchGeneration(nextGen);

        Instant now = Instant.now();
        DispatchEvent event = new DispatchEvent(
                DispatchEvent.TYPE_DISPATCH_ORDER,
                order.getId(),
                null,
                initialRadiusKm,
                0,
                nextGen,
                now
        );
        return outboxEventRepository.save(OutboxEvent.builder()
                .eventType(DispatchEvent.TYPE_DISPATCH_ORDER)
                .aggregateId(order.getId())
                .generation(nextGen)
                .payload(toJson(event))
                .nextAttemptAt(now)
                .build());
    }

    /**
     * Called INSIDE an already-locked Order transaction (e.g. after offer expiration or
     * ineligible-rider invalidation) to advance generation and enqueue the next dispatch attempt.
     */
    public OutboxEvent recordNextDispatchAttempt(Order order, double radiusKm, int retryCount, long delaySeconds, Instant now) {
        int nextGen = order.getDispatchGeneration() + 1;
        order.setDispatchGeneration(nextGen);
        order.setDispatchStatus(DispatchStatus.SEARCHING);
        orderRepository.save(order);

        DispatchEvent event = new DispatchEvent(
                DispatchEvent.TYPE_DISPATCH_ORDER,
                order.getId(),
                null,
                radiusKm,
                retryCount,
                nextGen,
                now
        );
        return outboxEventRepository.save(OutboxEvent.builder()
                .eventType(DispatchEvent.TYPE_DISPATCH_ORDER)
                .aggregateId(order.getId())
                .generation(nextGen)
                .payload(toJson(event))
                .nextAttemptAt(delaySeconds > 0 ? now.plusSeconds(delaySeconds) : now)
                .build());
    }

    /**
     * Processes an asynchronous order dispatch event.
     * Never holds PostgreSQL locks during Redis GEO search.
     */
    public void processDispatch(DispatchEvent event) {
        if (event == null || event.orderId() == null) {
            return;
        }

        UUID orderId = event.orderId();
        double searchRadiusKm = event.radiusKm() > 0 ? event.radiusKm() : initialRadiusKm;

        // 1. Short read-only check + fetch restaurant pickup coordinates and prior offered riders
        OrderSnapshot snapshot = readTx.execute(status -> {
            Order order = orderRepository.findById(orderId).orElse(null);
            if (order == null || order.getStatus() != OrderStatus.READY || order.getAssignedRider() != null) {
                return null;
            }
            if (event.generation() > 0 && order.getDispatchGeneration() != event.generation()) {
                return null;
            }
            if (dispatchOfferRepository.existsByOrderIdAndStatus(orderId, OfferStatus.PENDING)) {
                return null;
            }
            List<DispatchOffer> priorOffers = dispatchOfferRepository.findByOrderId(orderId);
            Set<UUID> previouslyOffered = new HashSet<>(priorOffers.size());
            for (DispatchOffer offer : priorOffers) {
                previouslyOffered.add(offer.getRider().getId());
            }
            return new OrderSnapshot(
                    order.getRestaurant().getLatitude(),
                    order.getRestaurant().getLongitude(),
                    previouslyOffered
            );
        });

        if (snapshot == null) {
            return;
        }

        // 2. Search Redis GEO using RESTAURANT coordinates (outside any DB lock/transaction).
        //    Return ranked eligible candidates preferring riders not yet offered this order.
        List<NearbyRiderResponse> rankedCandidates = findRankedCandidates(
                snapshot.restaurantLat(),
                snapshot.restaurantLng(),
                searchRadiusKm,
                snapshot.previouslyOfferedRiderIds()
        );

        // 3. Reacquire DB locks (Order -> Rider), verify generation & authoritative effective capacity:
        //    effectiveCapacity = capacity - activeOrders - unexpiredPendingOffers.
        //    If a candidate lost effective capacity concurrently, try the next nearest candidate promptly.
        try {
            writeTx.executeWithoutResult(status -> {
                Order order = orderRepository.findByIdForUpdate(orderId).orElse(null);
                if (order == null || order.getStatus() != OrderStatus.READY || order.getAssignedRider() != null) {
                    return;
                }
                if (event.generation() > 0 && order.getDispatchGeneration() != event.generation()) {
                    return;
                }
                if (dispatchOfferRepository.existsByOrderIdAndStatus(orderId, OfferStatus.PENDING)) {
                    return;
                }

                Instant now = Instant.now();

                if (rankedCandidates.isEmpty()) {
                    scheduleRetry(order, searchRadiusKm, event.retryCount(), now);
                    log.info("dispatch outcome=retry_scheduled reason=no_eligible_rider orderId={} generation={} retryCount={} nextGeneration={} thread={}",
                            orderId, event.generation(), event.retryCount(), order.getDispatchGeneration(), Thread.currentThread().getName());
                    return;
                }

                NearbyRiderResponse selected = null;
                Rider lockedRider = null;
                for (NearbyRiderResponse candidate : rankedCandidates) {
                    Rider rider = riderRepository.findByIdForUpdate(candidate.riderId()).orElse(null);
                    if (rider == null || !rider.getUser().isEnabled() || !rider.isActive()) {
                        continue;
                    }
                    long unexpiredPending = dispatchOfferRepository.countUnexpiredPendingOffersForRider(rider.getId(), now);
                    long effectiveCapacity = rider.getAvailableCapacity() - unexpiredPending;
                    if (effectiveCapacity > 0) {
                        selected = candidate;
                        lockedRider = rider;
                        break;
                    }
                }

                if (selected == null || lockedRider == null) {
                    scheduleRetry(order, searchRadiusKm, event.retryCount(), now);
                    log.info("dispatch outcome=retry_scheduled reason=no_effective_capacity orderId={} candidatesChecked={} generation={} retryCount={} nextGeneration={} thread={}",
                            orderId, rankedCandidates.size(), event.generation(), event.retryCount(), order.getDispatchGeneration(), Thread.currentThread().getName());
                    return;
                }

                int nextAttempt = dispatchOfferRepository.findMaxAttemptNumberByOrderId(orderId) + 1;
                Instant expiresAt = now.plusSeconds(offerExpirySeconds);

                // Do NOT assign rider or increment activeOrders here (occurs in M4-B acceptance)
                DispatchOffer offer = dispatchOfferRepository.save(DispatchOffer.builder()
                        .order(order)
                        .rider(lockedRider)
                        .status(OfferStatus.PENDING)
                        .attemptNumber(nextAttempt)
                        .distanceMeters(selected.distanceMeters())
                        .createdAt(now)
                        .expiresAt(expiresAt)
                        .build());

                order.setDispatchStatus(DispatchStatus.OFFER_PENDING);
                orderRepository.save(order);

                log.info("dispatch outcome=offer_created orderId={} offerId={} riderId={} attempt={} generation={} retryCount={} thread={}",
                        orderId, offer.getId(), lockedRider.getId(), nextAttempt, order.getDispatchGeneration(), event.retryCount(), Thread.currentThread().getName());

                // Persist expiry outbox event in the same transaction so scheduling cannot be lost
                DispatchEvent expiryEvent = new DispatchEvent(
                        DispatchEvent.TYPE_DISPATCH_EXPIRY,
                        order.getId(),
                        offer.getId(),
                        searchRadiusKm,
                        event.retryCount(),
                        order.getDispatchGeneration(),
                        now
                );
                outboxEventRepository.save(OutboxEvent.builder()
                        .eventType(DispatchEvent.TYPE_DISPATCH_EXPIRY)
                        .aggregateId(offer.getId())
                        .generation(order.getDispatchGeneration())
                        .payload(toJson(expiryEvent))
                        .nextAttemptAt(expiresAt)
                        .build());
            });
        } catch (DataIntegrityViolationException ex) {
            // Only suppress confirmed duplicate pending-offer or generation conflicts checked outside the failed tx.
            // Propagate unexpected integrity violations so RabbitMQ retries / dead-letters them.
            Boolean hasPendingOffer = readTx.execute(
                    status -> dispatchOfferRepository.existsByOrderIdAndStatus(orderId, OfferStatus.PENDING)
            );
            if (Boolean.TRUE.equals(hasPendingOffer)) {
                log.debug("Ignoring concurrent duplicate pending offer for order {}", orderId);
                return;
            }
            if (event.generation() > 0) {
                int expectedNextGen = event.generation() + 1;
                Boolean hasNextGen = readTx.execute(
                        status -> outboxEventRepository.existsByAggregateIdAndEventTypeAndGeneration(
                                orderId, DispatchEvent.TYPE_DISPATCH_ORDER, expectedNextGen
                        )
                );
                if (Boolean.TRUE.equals(hasNextGen)) {
                    log.debug("Ignoring concurrent duplicate retry generation {} for order {}", expectedNextGen, orderId);
                    return;
                }
            }
            throw ex;
        }
    }

    /**
     * Expires a pending offer if its persisted expiresAt has passed, then schedules the next search.
     * Consistent global lock order: Order -> Offer.
     */
    public void processExpiry(UUID offerId) {
        if (offerId == null) {
            return;
        }

        UUID orderId = readTx.execute(status -> dispatchOfferRepository.findById(offerId)
                .map(offer -> offer.getOrder().getId())
                .orElse(null));

        if (orderId == null) {
            return;
        }

        writeTx.executeWithoutResult(status -> {
            // Lock order first, then offer (consistent global lock ordering)
            Order order = orderRepository.findByIdForUpdate(orderId).orElse(null);
            DispatchOffer offer = dispatchOfferRepository.findByIdForUpdate(offerId).orElse(null);

            if (order == null || offer == null || offer.getStatus() != OfferStatus.PENDING) {
                return;
            }

            Instant now = Instant.now();

            // If expiry message arrived early, reschedule for the remaining duration
            if (now.isBefore(offer.getExpiresAt())) {
                DispatchEvent reschedule = new DispatchEvent(
                        DispatchEvent.TYPE_DISPATCH_EXPIRY,
                        order.getId(),
                        offer.getId(),
                        initialRadiusKm,
                        0,
                        order.getDispatchGeneration(),
                        now
                );
                outboxEventRepository.save(OutboxEvent.builder()
                        .eventType(DispatchEvent.TYPE_DISPATCH_EXPIRY)
                        .aggregateId(offer.getId())
                        .generation(order.getDispatchGeneration())
                        .payload(toJson(reschedule))
                        .nextAttemptAt(offer.getExpiresAt())
                        .build());
                return;
            }

            offer.setStatus(OfferStatus.EXPIRED);
            offer.setRespondedAt(now);
            dispatchOfferRepository.save(offer);

            if (order.getStatus() == OrderStatus.READY && order.getAssignedRider() == null) {
                recordNextDispatchAttempt(order, initialRadiusKm, 0, 0L, now);
            }
            log.info("dispatch outcome=offer_expired orderId={} offerId={} generation={} orderStatus={} thread={}",
                    orderId, offerId, order.getDispatchGeneration(), order.getStatus(), Thread.currentThread().getName());
        });
    }

    /**
     * Recovery sweep for any missed expiration messages. Persisted expiresAt is authoritative.
     */
    @Scheduled(fixedDelay = 5000)
    public void recoverMissedExpirations() {
        List<UUID> expiredIds = readTx.execute(status -> dispatchOfferRepository
                .findByStatusAndExpiresAtBefore(OfferStatus.PENDING, Instant.now())
                .stream()
                .map(DispatchOffer::getId)
                .toList());

        if (expiredIds == null || expiredIds.isEmpty()) {
            return;
        }
        for (UUID offerId : expiredIds) {
            try {
                processExpiry(offerId);
            } catch (Exception ex) {
                log.warn("Failed to recover expired offer {}: {}", offerId, ex.getMessage());
            }
        }
    }

    public double getInitialRadiusKm() {
        return initialRadiusKm;
    }

    private List<NearbyRiderResponse> findRankedCandidates(
            double restaurantLat,
            double restaurantLng,
            double searchRadiusKm,
            Set<UUID> previouslyOfferedRiderIds
    ) {
        int searchLimit = INITIAL_CANDIDATE_SEARCH_LIMIT;
        while (true) {
            List<NearbyRiderResponse> candidates = riderSearchService.findNearbyEligibleRiders(
                    restaurantLat,
                    restaurantLng,
                    searchRadiusKm,
                    searchLimit
            );
            if (candidates == null || candidates.isEmpty()) {
                return List.of();
            }

            List<NearbyRiderResponse> fresh = new ArrayList<>();
            List<NearbyRiderResponse> reused = new ArrayList<>();
            for (NearbyRiderResponse candidate : candidates) {
                if (!previouslyOfferedRiderIds.contains(candidate.riderId())) {
                    fresh.add(candidate);
                } else {
                    reused.add(candidate);
                }
            }

            if (!fresh.isEmpty() || candidates.size() < searchLimit || searchLimit >= MAX_CANDIDATE_SEARCH_LIMIT) {
                List<NearbyRiderResponse> ranked = new ArrayList<>(fresh.size() + reused.size());
                ranked.addAll(fresh);
                ranked.addAll(reused);
                return ranked;
            }
            searchLimit = Math.min(searchLimit * 2, MAX_CANDIDATE_SEARCH_LIMIT);
        }
    }

    private void scheduleRetry(Order order, double currentRadiusKm, int retryCount, Instant now) {
        double nextRadius = escalateRadius(currentRadiusKm);
        int nextRetry = retryCount + 1;
        long delaySeconds = Math.min(MAX_RETRY_BACKOFF_SECONDS, retryBackoffSeconds * Math.min(nextRetry, 12));
        recordNextDispatchAttempt(order, nextRadius, nextRetry, delaySeconds, now);
    }

    private double escalateRadius(double currentRadiusKm) {
        if (currentRadiusKm < expandedRadiusKm) {
            return expandedRadiusKm;
        }
        if (currentRadiusKm < maxRadiusKm) {
            return maxRadiusKm;
        }
        return maxRadiusKm;
    }

    private String toJson(DispatchEvent event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (Exception ex) {
            throw new RuntimeException("Failed to serialize DispatchEvent", ex);
        }
    }

    private record OrderSnapshot(
            double restaurantLat,
            double restaurantLng,
            Set<UUID> previouslyOfferedRiderIds
    ) {
    }
}
