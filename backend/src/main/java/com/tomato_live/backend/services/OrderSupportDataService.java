package com.tomato_live.backend.services;

import com.tomato_live.backend.dto.OrderSupportContext;
import com.tomato_live.backend.models.DelayReason;
import com.tomato_live.backend.models.OfferStatus;
import com.tomato_live.backend.models.Order;
import com.tomato_live.backend.models.OrderStatus;
import com.tomato_live.backend.models.User;
import com.tomato_live.backend.repositories.DispatchOfferRepository;
import com.tomato_live.backend.repositories.OrderRepository;
import com.tomato_live.backend.services.EtaService.EtaResult;
import com.tomato_live.backend.services.OrderService.ForbiddenException;
import com.tomato_live.backend.services.OrderService.ResourceNotFoundException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Service
public class OrderSupportDataService {

    private final OrderRepository orderRepository;
    private final DispatchOfferRepository dispatchOfferRepository;
    private final StringRedisTemplate stringRedisTemplate;
    private final EtaService etaService;
    private final DelayClassificationService delayClassificationService;

    public OrderSupportDataService(
            OrderRepository orderRepository,
            DispatchOfferRepository dispatchOfferRepository,
            StringRedisTemplate stringRedisTemplate,
            EtaService etaService,
            DelayClassificationService delayClassificationService
    ) {
        this.orderRepository = orderRepository;
        this.dispatchOfferRepository = dispatchOfferRepository;
        this.stringRedisTemplate = stringRedisTemplate;
        this.etaService = etaService;
        this.delayClassificationService = delayClassificationService;
    }

    /**
     * Builds an immutable, customer-safe OrderSupportContext.
     * - Enforces order ownership inside a short read-only DB transaction (respects open-in-view=false).
     * - Performs Redis lookups strictly OUTSIDE PostgreSQL transactions.
     * - Never touches Redis or exposes rider location for DELIVERED or CANCELLED orders.
     * - Distinguishes Redis unavailability (riderOnline = null) from confirmed offline (Boolean.FALSE).
     */
    public OrderSupportContext buildAuthorizedContext(UUID orderId, User currentUser) {
        OrderSnapshot snapshot = loadOrderSnapshot(orderId, currentUser);
        Instant now = Instant.now();

        boolean isTerminal = snapshot.orderStatus() == OrderStatus.DELIVERED
                || snapshot.orderStatus() == OrderStatus.CANCELLED;

        Boolean riderOnline = null;
        boolean liveLocationAvailable = false;
        Double riderLat = null;
        Double riderLng = null;

        // NEVER query Redis or expose rider presence/location for terminal orders
        if (!isTerminal && snapshot.assignedRiderId() != null) {
            RedisRiderState redisState = readRiderStateSafely(snapshot.assignedRiderId());
            riderOnline = redisState.online();
            riderLat = redisState.lat();
            riderLng = redisState.lng();
            liveLocationAvailable = Boolean.TRUE.equals(riderOnline) && riderLat != null && riderLng != null;
        }

        EtaResult rawEta = etaService.calculateEta(
                snapshot.orderStatus(),
                snapshot.updatedAt(),
                snapshot.restaurantLat(),
                snapshot.restaurantLng(),
                snapshot.deliveryLat(),
                snapshot.deliveryLng(),
                riderLat,
                riderLng,
                Boolean.TRUE.equals(riderOnline),
                now
        );

        EtaResult eta = resolveSupportEta(
                snapshot.orderStatus(),
                snapshot.paymentStatus(),
                snapshot.assignedRiderId() != null,
                liveLocationAvailable,
                rawEta
        );

        DelayReason delayReason = delayClassificationService.classify(
                snapshot.orderStatus(),
                snapshot.paymentStatus(),
                snapshot.assignedRiderId() != null,
                riderOnline,
                snapshot.expiredOfferCount(),
                snapshot.pickedUpAt(),
                now
        );

        return new OrderSupportContext(
                snapshot.orderId(),
                snapshot.orderStatus(),
                snapshot.paymentStatus(),
                snapshot.dispatchStatus(),
                snapshot.restaurantName(),
                snapshot.total(),
                snapshot.createdAt(),
                snapshot.readyAt(),
                snapshot.assignedAt(),
                snapshot.pickedUpAt(),
                snapshot.deliveredAt(),
                snapshot.assignedRiderId() != null,
                riderOnline,
                liveLocationAvailable,
                snapshot.expiredOfferCount(),
                snapshot.pendingOffer(),
                eta.etaSeconds(),
                eta.estimatedDeliveryAt(),
                delayReason,
                now
        );
    }

    @Transactional(readOnly = true)
    protected OrderSnapshot loadOrderSnapshot(UUID orderId, User currentUser) {
        Order order = orderRepository.findByIdWithTrackingDetails(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));

        if (!order.getCustomer().getId().equals(currentUser.getId())) {
            throw new ForbiddenException("You do not have permission to access support for this order");
        }

        int expiredOffers = (int) dispatchOfferRepository.countByOrderIdAndStatus(orderId, OfferStatus.EXPIRED);
        boolean pendingOffer = dispatchOfferRepository.existsByOrderIdAndStatus(orderId, OfferStatus.PENDING);

        return new OrderSnapshot(
                order.getId(),
                order.getStatus(),
                order.getPaymentStatus(),
                order.getDispatchStatus(),
                order.getRestaurant().getName(),
                order.getRestaurant().getLatitude(),
                order.getRestaurant().getLongitude(),
                order.getDeliveryLatitude(),
                order.getDeliveryLongitude(),
                order.getTotal(),
                order.getCreatedAt(),
                order.getUpdatedAt(),
                order.getReadyAt(),
                order.getAssignedAt(),
                order.getPickedUpAt(),
                order.getDeliveredAt(),
                order.getAssignedRider() != null ? order.getAssignedRider().getId() : null,
                expiredOffers,
                pendingOffer
        );
    }

    private EtaResult resolveSupportEta(
            OrderStatus status,
            com.tomato_live.backend.models.PaymentStatus paymentStatus,
            boolean riderAssigned,
            boolean liveLocationAvailable,
            EtaResult rawEta
    ) {
        if (status == null || rawEta == null) {
            return EtaResult.unavailable();
        }
        return switch (status) {
            case PLACED, CANCELLED -> EtaResult.unavailable();
            case DELIVERED -> rawEta;
            case ACCEPTED -> paymentStatus == com.tomato_live.backend.models.PaymentStatus.PAID
                    && rawEta.etaSeconds() != null && rawEta.etaSeconds() > 0
                    ? rawEta
                    : EtaResult.unavailable();
            case READY, PICKED_UP -> riderAssigned && liveLocationAvailable
                    && rawEta.etaSeconds() != null && rawEta.etaSeconds() > 0
                    ? rawEta
                    : EtaResult.unavailable();
        };
    }

    private RedisRiderState readRiderStateSafely(UUID riderId) {
        try {
            String presence = stringRedisTemplate.opsForValue()
                    .get(RiderLocationService.presenceKey(riderId.toString()));
            if (presence == null || presence.isBlank()) {
                // Redis responded cleanly; key absent/expired -> confirmed offline
                return new RedisRiderState(Boolean.FALSE, null, null);
            }
            Map<Object, Object> hash = stringRedisTemplate.opsForHash()
                    .entries(RiderLocationService.locationKey(riderId.toString()));
            Double lat = parseDouble(hash.get("lat"));
            Double lng = parseDouble(hash.get("lng"));
            return new RedisRiderState(Boolean.TRUE, lat, lng);
        } catch (Exception ex) {
            // Redis failure is UNKNOWN (null), NOT confirmed offline
            return new RedisRiderState(null, null, null);
        }
    }

    private Double parseDouble(Object value) {
        if (value == null) {
            return null;
        }
        try {
            double parsed = Double.parseDouble(value.toString());
            return Double.isFinite(parsed) ? parsed : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private record RedisRiderState(Boolean online, Double lat, Double lng) {
    }

    protected record OrderSnapshot(
            UUID orderId,
            OrderStatus orderStatus,
            com.tomato_live.backend.models.PaymentStatus paymentStatus,
            com.tomato_live.backend.models.DispatchStatus dispatchStatus,
            String restaurantName,
            double restaurantLat,
            double restaurantLng,
            double deliveryLat,
            double deliveryLng,
            BigDecimal total,
            Instant createdAt,
            Instant updatedAt,
            Instant readyAt,
            Instant assignedAt,
            Instant pickedUpAt,
            Instant deliveredAt,
            UUID assignedRiderId,
            int expiredOfferCount,
            boolean pendingOffer
    ) {
    }
}
