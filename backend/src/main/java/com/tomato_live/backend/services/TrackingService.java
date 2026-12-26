package com.tomato_live.backend.services;

import com.tomato_live.backend.dto.TrackingEventResponse.EtaUpdatedPayload;
import com.tomato_live.backend.dto.TrackingEventResponse.OrderStatusPayload;
import com.tomato_live.backend.dto.TrackingEventResponse.RiderAssignedPayload;
import com.tomato_live.backend.dto.TrackingEventResponse.RiderLocationPayload;
import com.tomato_live.backend.dto.TrackingEventResponse.RiderOfflinePayload;
import com.tomato_live.backend.dto.TrackingEventResponse.TrackingCompletedPayload;
import com.tomato_live.backend.dto.TrackingSnapshotResponse;
import com.tomato_live.backend.dto.TrackingSnapshotResponse.Coordinate;
import com.tomato_live.backend.dto.TrackingSnapshotResponse.RestaurantInfo;
import com.tomato_live.backend.dto.TrackingSnapshotResponse.RiderInfo;
import com.tomato_live.backend.events.OrderStatusChangedEvent;
import com.tomato_live.backend.events.RiderAssignedEvent;
import com.tomato_live.backend.events.RiderLocationUpdatedEvent;
import com.tomato_live.backend.models.DispatchStatus;
import com.tomato_live.backend.models.Order;
import com.tomato_live.backend.models.OrderStatus;
import com.tomato_live.backend.models.PaymentStatus;
import com.tomato_live.backend.models.User;
import com.tomato_live.backend.models.UserRole;
import com.tomato_live.backend.repositories.OrderRepository;
import com.tomato_live.backend.services.EtaService.EtaResult;
import com.tomato_live.backend.services.OrderService.ForbiddenException;
import com.tomato_live.backend.services.OrderService.ResourceNotFoundException;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class TrackingService {

    private final OrderRepository orderRepository;
    private final StringRedisTemplate stringRedisTemplate;
    private final TrackingEmitterRegistry registry;
    private final EtaService etaService;

    // Lightweight immutable metadata cached ONLY for actively tracked non-terminal orders
    // so live rider pings can compute ETA with zero PostgreSQL queries.
    private final ConcurrentHashMap<UUID, TrackedOrderState> activeOrderStates = new ConcurrentHashMap<>();

    public TrackingService(
            OrderRepository orderRepository,
            StringRedisTemplate stringRedisTemplate,
            TrackingEmitterRegistry registry,
            EtaService etaService
    ) {
        this.orderRepository = orderRepository;
        this.stringRedisTemplate = stringRedisTemplate;
        this.registry = registry;
        this.etaService = etaService;
    }

    /**
     * Authorizes customer ownership, safely handles terminal orders WITHOUT touching Redis
     * or disclosing live rider location, and registers active subscribers before reconciling
     * fresh authoritative order state to prevent missed transitions during subscription.
     */
    public SseEmitter subscribe(UUID orderId, User currentUser) {
        if (currentUser == null || currentUser.getRole() != UserRole.CUSTOMER) {
            throw new ForbiddenException("Only the owning CUSTOMER can subscribe to order tracking");
        }

        // 1. Authorize ownership and check whether the order is already terminal
        OrderTrackingData initial = loadOrderTrackingData(orderId, currentUser);
        if (isTerminal(initial.status())) {
            return createTerminalStream(initial);
        }

        // 2. Register emitter BEFORE re-reading fresh state so concurrent transitions cannot be missed
        SseEmitter emitter = registry.register(
                orderId,
                null,
                () -> activeOrderStates.remove(orderId)
        );

        // 3. Reconcile against freshly loaded authoritative order state
        OrderTrackingData fresh = loadOrderTrackingData(orderId, currentUser);
        if (isTerminal(fresh.status())) {
            registry.removeEmitter(orderId, emitter, () -> activeOrderStates.remove(orderId));
            return createTerminalStream(fresh);
        }

        if (fresh.riderId() != null) {
            registry.bindRiderToOrder(fresh.riderId(), orderId);
        }

        activeOrderStates.put(orderId, new TrackedOrderState(
                fresh.status(),
                fresh.updatedAt(),
                fresh.riderId(),
                fresh.restaurant().lat(),
                fresh.restaurant().lng(),
                fresh.deliveryLocation().lat(),
                fresh.deliveryLocation().lng()
        ));

        Instant now = Instant.now();
        RiderInfo riderInfo = fresh.riderId() != null ? fetchRiderInfoFromRedis(fresh.riderId()) : null;

        EtaResult eta = etaService.calculateEta(
                fresh.status(),
                fresh.updatedAt(),
                fresh.restaurant().lat(),
                fresh.restaurant().lng(),
                fresh.deliveryLocation().lat(),
                fresh.deliveryLocation().lng(),
                riderInfo != null ? riderInfo.lat() : null,
                riderInfo != null ? riderInfo.lng() : null,
                riderInfo != null && riderInfo.online(),
                now
        );

        TrackingSnapshotResponse snapshot = new TrackingSnapshotResponse(
                fresh.orderId(),
                fresh.status(),
                fresh.paymentStatus(),
                fresh.dispatchStatus(),
                fresh.restaurant(),
                riderInfo,
                fresh.deliveryLocation(),
                eta.etaSeconds(),
                eta.estimatedDeliveryAt(),
                now
        );

        registry.sendToEmitter(orderId, emitter, "snapshot", snapshot);
        return emitter;
    }

    /**
     * Builds a safe final snapshot for DELIVERED / CANCELLED orders.
     * NEVER queries Redis, NEVER exposes rider coordinates/presence/timestamps,
     * and NEVER registers active rider-to-order associations.
     */
    private SseEmitter createTerminalStream(OrderTrackingData data) {
        Instant now = Instant.now();
        Long etaSeconds = data.status() == OrderStatus.DELIVERED ? 0L : null;
        Instant estimatedAt = data.status() == OrderStatus.DELIVERED
                ? (data.deliveredAt() != null ? data.deliveredAt() : now)
                : null;
        Instant terminalTime = data.status() == OrderStatus.DELIVERED && data.deliveredAt() != null
                ? data.deliveredAt()
                : (data.updatedAt() != null ? data.updatedAt() : now);

        TrackingSnapshotResponse safeSnapshot = new TrackingSnapshotResponse(
                data.orderId(),
                data.status(),
                data.paymentStatus(),
                data.dispatchStatus(),
                data.restaurant(),
                null, // NEVER disclose live rider data on terminal orders
                data.deliveryLocation(),
                etaSeconds,
                estimatedAt,
                terminalTime
        );
        TrackingCompletedPayload completed = new TrackingCompletedPayload(data.orderId(), data.status(), terminalTime);
        return registry.createTerminalEmitter("snapshot", safeSnapshot, "tracking_completed", completed);
    }

    @Transactional(readOnly = true)
    protected OrderTrackingData loadOrderTrackingData(UUID orderId, User currentUser) {
        Order order = orderRepository.findByIdWithTrackingDetails(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));

        if (!order.getCustomer().getId().equals(currentUser.getId())) {
            throw new ForbiddenException("You do not have permission to track this order");
        }

        RestaurantInfo restaurantInfo = new RestaurantInfo(
                order.getRestaurant().getId(),
                order.getRestaurant().getName(),
                order.getRestaurant().getLatitude(),
                order.getRestaurant().getLongitude()
        );
        Coordinate delivery = new Coordinate(order.getDeliveryLatitude(), order.getDeliveryLongitude());
        UUID riderId = order.getAssignedRider() != null ? order.getAssignedRider().getId() : null;

        return new OrderTrackingData(
                order.getId(),
                order.getStatus(),
                order.getPaymentStatus(),
                order.getDispatchStatus(),
                order.getUpdatedAt(),
                order.getDeliveredAt(),
                restaurantInfo,
                riderId,
                delivery
        );
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onOrderStatusChanged(OrderStatusChangedEvent event) {
        UUID orderId = event.orderId();
        if (!registry.hasSubscribers(orderId)) {
            return;
        }

        OrderStatusPayload statusPayload = new OrderStatusPayload(orderId, event.status(), event.timestamp());

        if (isTerminal(event.status())) {
            EtaUpdatedPayload terminalEta = event.status() == OrderStatus.DELIVERED
                    ? new EtaUpdatedPayload(orderId, 0L, event.timestamp(), event.timestamp())
                    : new EtaUpdatedPayload(orderId, null, null, event.timestamp());
            TrackingCompletedPayload completed = new TrackingCompletedPayload(
                    orderId,
                    event.status(),
                    event.timestamp()
            );
            registry.broadcastAndCompleteOrder(
                    orderId,
                    "order_status",
                    statusPayload,
                    "eta_updated",
                    terminalEta,
                    "tracking_completed",
                    completed,
                    () -> activeOrderStates.remove(orderId)
            );
            return;
        }

        TrackedOrderState updatedState = activeOrderStates.computeIfPresent(orderId, (id, state) ->
                new TrackedOrderState(
                        event.status(),
                        event.timestamp(),
                        state.riderId(),
                        state.restaurantLat(),
                        state.restaurantLng(),
                        state.deliveryLat(),
                        state.deliveryLng()
                ));

        registry.broadcast(orderId, "order_status", statusPayload);

        // Recalculate and publish updated ETA on ACCEPTED / READY / PICKED_UP transitions
        if (updatedState != null) {
            RiderInfo riderInfo = updatedState.riderId() != null
                    ? fetchRiderInfoFromRedis(updatedState.riderId())
                    : null;
            EtaResult eta = etaService.calculateEta(
                    updatedState.status(),
                    updatedState.statusUpdatedAt(),
                    updatedState.restaurantLat(),
                    updatedState.restaurantLng(),
                    updatedState.deliveryLat(),
                    updatedState.deliveryLng(),
                    riderInfo != null ? riderInfo.lat() : null,
                    riderInfo != null ? riderInfo.lng() : null,
                    riderInfo != null && riderInfo.online(),
                    event.timestamp()
            );
            registry.broadcast(orderId, "eta_updated", new EtaUpdatedPayload(
                    orderId,
                    eta.etaSeconds(),
                    eta.estimatedDeliveryAt(),
                    event.timestamp()
            ));
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onRiderAssigned(RiderAssignedEvent event) {
        UUID orderId = event.orderId();
        if (!registry.hasSubscribers(orderId)) {
            return;
        }

        registry.bindRiderToOrder(event.riderId(), orderId);

        activeOrderStates.computeIfPresent(orderId, (id, state) ->
                new TrackedOrderState(
                        state.status(),
                        state.statusUpdatedAt(),
                        event.riderId(),
                        state.restaurantLat(),
                        state.restaurantLng(),
                        state.deliveryLat(),
                        state.deliveryLng()
                ));

        registry.broadcast(orderId, "rider_assigned", new RiderAssignedPayload(
                orderId,
                event.riderId(),
                event.dispatchStatus(),
                event.timestamp()
        ));

        TrackedOrderState state = activeOrderStates.get(orderId);
        if (state == null) {
            return;
        }

        RiderInfo riderInfo = fetchRiderInfoFromRedis(event.riderId());
        if (riderInfo != null && riderInfo.online() && riderInfo.lat() != null && riderInfo.lng() != null) {
            EtaResult eta = etaService.calculateEta(
                    state.status(),
                    state.statusUpdatedAt(),
                    state.restaurantLat(),
                    state.restaurantLng(),
                    state.deliveryLat(),
                    state.deliveryLng(),
                    riderInfo.lat(),
                    riderInfo.lng(),
                    true,
                    event.timestamp()
            );
            registry.broadcast(orderId, "eta_updated", new EtaUpdatedPayload(
                    orderId,
                    eta.etaSeconds(),
                    eta.estimatedDeliveryAt(),
                    event.timestamp()
            ));
        }
    }

    @EventListener
    public void onRiderLocationUpdated(RiderLocationUpdatedEvent event) {
        Set<UUID> orderIds = registry.getTrackedOrderIdsForRider(event.riderId());
        if (orderIds.isEmpty()) {
            return;
        }

        registry.clearRiderOffline(event.riderId());

        for (UUID orderId : orderIds) {
            registry.broadcast(orderId, "rider_location", new RiderLocationPayload(
                    orderId,
                    event.riderId(),
                    event.lat(),
                    event.lng(),
                    event.updatedAt()
            ));

            TrackedOrderState state = activeOrderStates.get(orderId);
            if (state != null) {
                EtaResult eta = etaService.calculateEta(
                        state.status(),
                        state.statusUpdatedAt(),
                        state.restaurantLat(),
                        state.restaurantLng(),
                        state.deliveryLat(),
                        state.deliveryLng(),
                        event.lat(),
                        event.lng(),
                        true,
                        event.updatedAt()
                );
                registry.broadcast(orderId, "eta_updated", new EtaUpdatedPayload(
                        orderId,
                        eta.etaSeconds(),
                        eta.estimatedDeliveryAt(),
                        event.updatedAt()
                ));
            }
        }
    }

    /**
     * Lightweight shared presence monitor for actively tracked assigned riders only.
     * Batches Redis presence lookups via MGET and emits rider_offline only once per transition.
     */
    @Scheduled(fixedDelayString = "#{${app.sse.presence-check-seconds:5} * 1000}")
    public void checkTrackedRiderPresence() {
        List<UUID> riderIds = new ArrayList<>(registry.getTrackedRiderIds());
        if (riderIds.isEmpty()) {
            return;
        }

        List<String> keys = riderIds.stream()
                .map(id -> RiderLocationService.presenceKey(id.toString()))
                .toList();
        List<String> values;
        try {
            values = stringRedisTemplate.opsForValue().multiGet(keys);
        } catch (Exception ignored) {
            return;
        }
        if (values == null) {
            return;
        }

        Instant now = Instant.now();
        for (int i = 0; i < riderIds.size(); i++) {
            UUID riderId = riderIds.get(i);
            String presence = i < values.size() ? values.get(i) : null;
            boolean online = presence != null && !presence.isBlank();

            if (!online) {
                if (registry.markRiderOfflineIfNotAlready(riderId)) {
                    for (UUID orderId : registry.getTrackedOrderIdsForRider(riderId)) {
                        registry.broadcast(orderId, "rider_offline", new RiderOfflinePayload(orderId, riderId, now));
                        registry.broadcast(orderId, "eta_updated", new EtaUpdatedPayload(orderId, null, null, now));
                    }
                }
            } else {
                registry.clearRiderOffline(riderId);
            }
        }
    }

    private boolean isTerminal(OrderStatus status) {
        return status == OrderStatus.DELIVERED || status == OrderStatus.CANCELLED;
    }

    private RiderInfo fetchRiderInfoFromRedis(UUID riderId) {
        try {
            String presence = stringRedisTemplate.opsForValue()
                    .get(RiderLocationService.presenceKey(riderId.toString()));
            boolean online = presence != null && !presence.isBlank();
            if (!online) {
                return new RiderInfo(riderId, null, null, false, null);
            }

            Map<Object, Object> locationHash = stringRedisTemplate.opsForHash()
                    .entries(RiderLocationService.locationKey(riderId.toString()));
            Double lat = parseDouble(locationHash.get("lat"));
            Double lng = parseDouble(locationHash.get("lng"));
            Instant updatedAt = parseInstant(locationHash.get("updatedAt"));
            return new RiderInfo(riderId, lat, lng, true, updatedAt);
        } catch (Exception ex) {
            return new RiderInfo(riderId, null, null, false, null);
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

    private Instant parseInstant(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return Instant.parse(value.toString());
        } catch (DateTimeParseException ex) {
            return null;
        }
    }

    private record TrackedOrderState(
            OrderStatus status,
            Instant statusUpdatedAt,
            UUID riderId,
            double restaurantLat,
            double restaurantLng,
            double deliveryLat,
            double deliveryLng
    ) {
    }

    protected record OrderTrackingData(
            UUID orderId,
            OrderStatus status,
            PaymentStatus paymentStatus,
            DispatchStatus dispatchStatus,
            Instant updatedAt,
            Instant deliveredAt,
            RestaurantInfo restaurant,
            UUID riderId,
            Coordinate deliveryLocation
    ) {
    }
}
