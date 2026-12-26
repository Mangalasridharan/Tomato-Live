package com.tomato_live.backend.services;

import com.tomato_live.backend.dto.OfferAcceptResponse;
import com.tomato_live.backend.dto.RiderOffersResponse;
import com.tomato_live.backend.dto.RiderOffersResponse.OfferItem;
import com.tomato_live.backend.events.RiderAssignedEvent;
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
import com.tomato_live.backend.services.RiderLocationService.ForbiddenException;
import com.tomato_live.backend.services.RiderLocationService.ResourceNotFoundException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;

@Service
public class DispatchOfferService {

    private final RiderRepository riderRepository;
    private final OrderRepository orderRepository;
    private final DispatchOfferRepository dispatchOfferRepository;
    private final DispatchService dispatchService;
    private final StringRedisTemplate stringRedisTemplate;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate writeTx;
    private final TransactionTemplate readTx;
    private final long presenceTtlSeconds;

    public DispatchOfferService(
            RiderRepository riderRepository,
            OrderRepository orderRepository,
            DispatchOfferRepository dispatchOfferRepository,
            DispatchService dispatchService,
            StringRedisTemplate stringRedisTemplate,
            ApplicationEventPublisher eventPublisher,
            PlatformTransactionManager transactionManager,
            @Value("${app.rider.presence-ttl-seconds:60}") long presenceTtlSeconds
    ) {
        this.riderRepository = riderRepository;
        this.orderRepository = orderRepository;
        this.dispatchOfferRepository = dispatchOfferRepository;
        this.dispatchService = dispatchService;
        this.stringRedisTemplate = stringRedisTemplate;
        this.eventPublisher = eventPublisher;
        this.presenceTtlSeconds = presenceTtlSeconds;

        this.writeTx = new TransactionTemplate(transactionManager);
        this.writeTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        this.readTx = new TransactionTemplate(transactionManager);
        this.readTx.setReadOnly(true);
        this.readTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Transactional(readOnly = true)
    public RiderOffersResponse getActiveOffersForRider(UUID riderId, User currentUser) {
        if (currentUser == null || currentUser.getRole() != UserRole.RIDER) {
            throw new ForbiddenException("Only RIDER accounts can view rider offers");
        }

        UUID ownerUserId = riderRepository.findOwnerUserIdById(riderId)
                .orElseThrow(() -> new ResourceNotFoundException("Rider profile not found"));

        if (!ownerUserId.equals(currentUser.getId())) {
            throw new ForbiddenException("You cannot view another rider's offers");
        }

        Instant now = Instant.now();
        List<DispatchOffer> activeOffers = dispatchOfferRepository.findActivePendingOffersForRider(riderId, now);

        List<OfferItem> items = activeOffers.stream()
                .map(offer -> new OfferItem(offer.getId(), offer.getOrder().getId()))
                .toList();

        return new RiderOffersResponse(items);
    }

    /**
     * Atomically accepts a dispatch offer for the authenticated rider.
     *
     * Preliminary lookup uses scalar ID projections only (no managed JPA entities loaded
     * before acquiring authoritative locks), preventing stale persistence-context reads.
     *
     * Global database lock order: 1. Order -> 2. DispatchOffer -> 3. Rider.
     *
     * Redis presence timestamp is read OUTSIDE any PostgreSQL lock/transaction and
     * rechecked against `now` after acquiring locks (zero Redis calls while locked).
     *
     * If the offer is expired or the rider loses eligibility/capacity under the locks,
     * the invalidation + replacement dispatch outbox event COMMIT cleanly before throwing 409.
     */
    public OfferAcceptResponse acceptOffer(UUID riderId, UUID offerId, User currentUser) {
        if (currentUser == null || currentUser.getRole() != UserRole.RIDER) {
            throw new ForbiddenException("Only RIDER accounts can accept dispatch offers");
        }

        // 1. Identifier-only projection lookup (loads NO mutable managed entities into persistence context)
        UUID orderId = readTx.execute(status -> {
            UUID ownerUserId = riderRepository.findOwnerUserIdById(riderId)
                    .orElseThrow(() -> new ResourceNotFoundException("Rider profile not found"));
            if (!ownerUserId.equals(currentUser.getId())) {
                throw new ForbiddenException("You cannot accept offers for another rider");
            }

            OfferOwnershipProjection offerIds = dispatchOfferRepository.findOwnershipById(offerId)
                    .orElseThrow(() -> new ResourceNotFoundException("Offer not found"));
            if (!offerIds.getRiderId().equals(riderId)) {
                throw new ForbiddenException("This offer does not belong to the specified rider");
            }
            return offerIds.getOrderId();
        });

        // 2. Read server-generated presence timestamp from Redis OUTSIDE any DB lock/transaction
        String presenceRaw = stringRedisTemplate.opsForValue().get(RiderLocationService.presenceKey(riderId.toString()));
        Instant presenceExpiresAt = resolvePresenceExpiry(presenceRaw);

        // 3. Acquire locks in strict global order: Order -> DispatchOffer -> Rider
        AcceptResult result = writeTx.execute(status -> {
            Order order = orderRepository.findByIdForUpdate(orderId)
                    .orElseThrow(() -> new ResourceNotFoundException("Order not found"));
            DispatchOffer offer = dispatchOfferRepository.findByIdForUpdate(offerId)
                    .orElseThrow(() -> new ResourceNotFoundException("Offer not found"));
            Rider rider = riderRepository.findByIdForUpdate(riderId)
                    .orElseThrow(() -> new ResourceNotFoundException("Rider profile not found"));

            // Revalidate ownership & associations under the locks
            if (!rider.getUser().getId().equals(currentUser.getId())) {
                return AcceptResult.forbidden("You cannot accept offers for another rider");
            }
            if (!offer.getRider().getId().equals(riderId)) {
                return AcceptResult.forbidden("This offer does not belong to the specified rider");
            }
            if (!offer.getOrder().getId().equals(order.getId())) {
                return AcceptResult.conflict("Offer does not belong to the expected order");
            }

            // Revalidate offer and order state under the locks
            if (offer.getStatus() == OfferStatus.ACCEPTED) {
                return AcceptResult.conflict("Offer has already been accepted");
            }
            if (offer.getStatus() != OfferStatus.PENDING) {
                return AcceptResult.conflict("Offer is no longer pending: " + offer.getStatus());
            }
            if (order.getStatus() != OrderStatus.READY) {
                return AcceptResult.conflict("Order is no longer eligible for assignment: " + order.getStatus());
            }
            if (order.getAssignedRider() != null || order.getDispatchStatus() == DispatchStatus.ASSIGNED) {
                return AcceptResult.conflict("Order has already been assigned to a rider");
            }
            if (order.getDispatchStatus() != DispatchStatus.OFFER_PENDING) {
                return AcceptResult.conflict("Order dispatch status does not permit acceptance: " + order.getDispatchStatus());
            }

            Instant now = Instant.now();

            // Authoritative offer expiry check AFTER acquiring locks
            if (!now.isBefore(offer.getExpiresAt())) {
                offer.setStatus(OfferStatus.EXPIRED);
                offer.setRespondedAt(now);
                dispatchOfferRepository.save(offer);
                dispatchService.recordNextDispatchAttempt(order, dispatchService.getInitialRadiusKm(), 0, 0L, now);
                return AcceptResult.conflict("Offer has expired");
            }

            // Revalidate rider eligibility and presence freshness AFTER acquiring locks (no Redis call)
            if (!rider.getUser().isEnabled() || !rider.isActive()) {
                offer.setStatus(OfferStatus.CANCELLED);
                offer.setRespondedAt(now);
                dispatchOfferRepository.save(offer);
                dispatchService.recordNextDispatchAttempt(order, dispatchService.getInitialRadiusKm(), 0, 0L, now);
                return AcceptResult.conflict("Rider account is not eligible for assignment");
            }
            if (presenceExpiresAt == null || !now.isBefore(presenceExpiresAt)) {
                offer.setStatus(OfferStatus.CANCELLED);
                offer.setRespondedAt(now);
                dispatchOfferRepository.save(offer);
                dispatchService.recordNextDispatchAttempt(order, dispatchService.getInitialRadiusKm(), 0, 0L, now);
                return AcceptResult.conflict("Rider is currently offline or presence has expired");
            }
            if (rider.getActiveOrders() >= rider.getCapacity()) {
                offer.setStatus(OfferStatus.CANCELLED);
                offer.setRespondedAt(now);
                dispatchOfferRepository.save(offer);
                dispatchService.recordNextDispatchAttempt(order, dispatchService.getInitialRadiusKm(), 0, 0L, now);
                return AcceptResult.conflict("Rider is at full delivery capacity");
            }

            // Atomic assignment: order stays READY until PICKED_UP transition
            offer.setStatus(OfferStatus.ACCEPTED);
            offer.setRespondedAt(now);
            dispatchOfferRepository.save(offer);

            order.setAssignedRider(rider);
            order.setAssignedAt(now);
            order.setDispatchStatus(DispatchStatus.ASSIGNED);
            order.setDispatchGeneration(order.getDispatchGeneration() + 1);
            orderRepository.save(order);

            rider.setActiveOrders(rider.getActiveOrders() + 1);
            riderRepository.save(rider);

            // Delivered to SSE tracking listeners ONLY after transaction commits (AFTER_COMMIT)
            eventPublisher.publishEvent(new RiderAssignedEvent(
                    order.getId(),
                    rider.getId(),
                    DispatchStatus.ASSIGNED,
                    now
            ));

            return AcceptResult.accepted(new OfferAcceptResponse(
                    offer.getId(),
                    order.getId(),
                    rider.getId(),
                    OfferStatus.ACCEPTED,
                    order.getStatus(),
                    order.getDispatchStatus()
            ));
        });

        if (result == null) {
            throw new OfferConflictException("Offer acceptance could not be completed");
        }
        return switch (result.outcome()) {
            case ACCEPTED -> result.response();
            case FORBIDDEN -> throw new ForbiddenException(result.errorMessage());
            case CONFLICT -> throw new OfferConflictException(result.errorMessage());
        };
    }

    private Instant resolvePresenceExpiry(String presenceRaw) {
        if (presenceRaw == null || presenceRaw.isBlank()) {
            return null;
        }
        try {
            Instant pingedAt = Instant.parse(presenceRaw.trim());
            return pingedAt.plusSeconds(presenceTtlSeconds);
        } catch (DateTimeParseException ex) {
            // Presence value is non-ISO string (e.g. legacy marker); treat as non-fresh for safety
            return null;
        }
    }

    private enum Outcome {
        ACCEPTED, FORBIDDEN, CONFLICT
    }

    private record AcceptResult(Outcome outcome, OfferAcceptResponse response, String errorMessage) {
        static AcceptResult accepted(OfferAcceptResponse response) {
            return new AcceptResult(Outcome.ACCEPTED, response, null);
        }

        static AcceptResult forbidden(String message) {
            return new AcceptResult(Outcome.FORBIDDEN, null, message);
        }

        static AcceptResult conflict(String message) {
            return new AcceptResult(Outcome.CONFLICT, null, message);
        }
    }

    public static class OfferConflictException extends RuntimeException {
        public OfferConflictException(String message) {
            super(message);
        }
    }
}
