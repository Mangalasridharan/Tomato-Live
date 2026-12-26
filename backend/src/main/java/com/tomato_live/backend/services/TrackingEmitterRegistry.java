package com.tomato_live.backend.services;

import com.tomato_live.backend.dto.TrackingEventResponse.HeartbeatPayload;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Thread-safe in-memory SSE subscriber registry for a single Spring Boot instance.
 *
 * Uses bounded striped single-threaded delivery workers (4 stripes):
 * - Preserves strict FIFO event ordering per subscriber (each emitter maps to one stripe).
 * - Isolates slow or stalled subscribers so unrelated clients progress independently.
 * - Strictly bounds thread count and queue memory.
 * - Guarantees terminal cleanup runs even if delivery fails or queues saturate.
 *
 * Never stores JPA entities.
 */
@Component
public class TrackingEmitterRegistry {

    private static final Logger log = LoggerFactory.getLogger(TrackingEmitterRegistry.class);
    private static final int STRIPE_COUNT = 4;
    private static final int STRIPE_QUEUE_CAPACITY = 512;

    private final long timeoutMs;
    private final ConcurrentHashMap<UUID, CopyOnWriteArraySet<SseEmitter>> emittersByOrder = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Set<UUID>> ordersByRider = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, UUID> riderByOrder = new ConcurrentHashMap<>();
    private final Set<UUID> offlineNotifiedRiders = ConcurrentHashMap.newKeySet();
    private final ExecutorService[] stripeExecutors = new ExecutorService[STRIPE_COUNT];

    public TrackingEmitterRegistry(@Value("${app.sse.timeout-ms:1800000}") long timeoutMs) {
        this.timeoutMs = timeoutMs;
        for (int i = 0; i < STRIPE_COUNT; i++) {
            final int stripeIndex = i;
            this.stripeExecutors[i] = new ThreadPoolExecutor(
                    1,
                    1,
                    0L,
                    TimeUnit.MILLISECONDS,
                    new ArrayBlockingQueue<>(STRIPE_QUEUE_CAPACITY),
                    runnable -> {
                        Thread t = new Thread(runnable, "sse-delivery-" + stripeIndex);
                        t.setDaemon(true);
                        return t;
                    },
                    new ThreadPoolExecutor.AbortPolicy()
            );
        }
    }

    public SseEmitter register(UUID orderId, UUID assignedRiderId, Runnable onOrderFullyDisconnected) {
        SseEmitter emitter = new SseEmitter(timeoutMs);

        Runnable cleanup = () -> removeEmitter(orderId, emitter, onOrderFullyDisconnected);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(() -> {
            try {
                emitter.complete();
            } catch (Exception ignored) {
            }
            cleanup.run();
        });
        emitter.onError(ex -> cleanup.run());

        emittersByOrder.compute(orderId, (id, existing) -> {
            CopyOnWriteArraySet<SseEmitter> set = existing != null ? existing : new CopyOnWriteArraySet<>();
            set.add(emitter);
            return set;
        });

        if (assignedRiderId != null) {
            bindRiderToOrder(assignedRiderId, orderId);
        }

        return emitter;
    }

    public SseEmitter createTerminalEmitter(String snapshotEvent, Object snapshotPayload, String completedEvent, Object completedPayload) {
        SseEmitter emitter = new SseEmitter(timeoutMs);
        submitForEmitter(emitter, () -> {
            try {
                emitter.send(SseEmitter.event().name(snapshotEvent).data(snapshotPayload));
                emitter.send(SseEmitter.event().name(completedEvent).data(completedPayload));
                emitter.complete();
            } catch (IOException | IllegalStateException ignored) {
                try {
                    emitter.complete();
                } catch (Exception ignored2) {
                }
            }
        });
        return emitter;
    }

    public void bindRiderToOrder(UUID riderId, UUID orderId) {
        if (riderId == null || orderId == null) {
            return;
        }
        if (!emittersByOrder.containsKey(orderId)) {
            return;
        }
        UUID previousRider = riderByOrder.put(orderId, riderId);
        if (previousRider != null && !previousRider.equals(riderId)) {
            unlinkOrderFromRider(previousRider, orderId);
        }
        ordersByRider.compute(riderId, (id, existing) -> {
            Set<UUID> orders = existing != null ? existing : ConcurrentHashMap.newKeySet();
            orders.add(orderId);
            return orders;
        });
    }

    public Set<UUID> getTrackedOrderIdsForRider(UUID riderId) {
        if (riderId == null) {
            return Set.of();
        }
        Set<UUID> orders = ordersByRider.get(riderId);
        return orders != null ? Set.copyOf(orders) : Set.of();
    }

    public Set<UUID> getTrackedRiderIds() {
        return Set.copyOf(ordersByRider.keySet());
    }

    public boolean markRiderOfflineIfNotAlready(UUID riderId) {
        return offlineNotifiedRiders.add(riderId);
    }

    public boolean clearRiderOffline(UUID riderId) {
        return offlineNotifiedRiders.remove(riderId);
    }

    public boolean hasSubscribers(UUID orderId) {
        CopyOnWriteArraySet<SseEmitter> set = emittersByOrder.get(orderId);
        return set != null && !set.isEmpty();
    }

    public int getSubscriberCount(UUID orderId) {
        CopyOnWriteArraySet<SseEmitter> set = emittersByOrder.get(orderId);
        return set != null ? set.size() : 0;
    }

    public void sendToEmitter(UUID orderId, SseEmitter emitter, String eventName, Object payload) {
        submitForEmitter(emitter, () -> deliverSingle(orderId, emitter, eventName, payload));
    }

    public void broadcast(UUID orderId, String eventName, Object payload) {
        CopyOnWriteArraySet<SseEmitter> emitters = emittersByOrder.get(orderId);
        if (emitters == null || emitters.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : emitters) {
            submitForEmitter(emitter, () -> deliverSingle(orderId, emitter, eventName, payload));
        }
    }

    public void broadcastAndCompleteOrder(
            UUID orderId,
            String statusEventName,
            Object statusPayload,
            String etaEventName,
            Object etaPayload,
            String completedEventName,
            Object completedPayload,
            Runnable onOrderClosed
    ) {
        // Always remove order & rider links immediately so no further events leak to this order
        CopyOnWriteArraySet<SseEmitter> emitters = emittersByOrder.remove(orderId);
        cleanupRiderLinkForOrder(orderId);
        if (onOrderClosed != null) {
            onOrderClosed.run();
        }
        if (emitters == null || emitters.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : emitters) {
            boolean submitted = submitForEmitter(emitter, () -> {
                try {
                    emitter.send(SseEmitter.event().name(statusEventName).data(statusPayload));
                    if (etaPayload != null) {
                        emitter.send(SseEmitter.event().name(etaEventName).data(etaPayload));
                    }
                    emitter.send(SseEmitter.event().name(completedEventName).data(completedPayload));
                    emitter.complete();
                } catch (IOException | IllegalStateException ignored) {
                    // Client already disconnected
                }
            });
            if (!submitted) {
                try {
                    emitter.complete();
                } catch (Exception ignored) {
                }
            }
        }
    }

    public void removeEmitter(UUID orderId, SseEmitter emitter, Runnable onOrderFullyDisconnected) {
        boolean becameEmpty = false;
        CopyOnWriteArraySet<SseEmitter> remaining = emittersByOrder.computeIfPresent(orderId, (id, set) -> {
            set.remove(emitter);
            return set.isEmpty() ? null : set;
        });
        if (remaining == null) {
            becameEmpty = true;
            cleanupRiderLinkForOrder(orderId);
        }
        if (becameEmpty && onOrderFullyDisconnected != null) {
            onOrderFullyDisconnected.run();
        }
    }

    @Scheduled(fixedDelayString = "#{${app.sse.heartbeat-seconds:15} * 1000}")
    public void sendHeartbeats() {
        if (emittersByOrder.isEmpty()) {
            return;
        }
        HeartbeatPayload heartbeat = new HeartbeatPayload(Instant.now());
        List<UUID> activeOrderIds = new ArrayList<>(emittersByOrder.keySet());
        for (UUID orderId : activeOrderIds) {
            broadcast(orderId, "heartbeat", heartbeat);
        }
    }

    @PreDestroy
    public void shutdown() {
        for (UUID orderId : new ArrayList<>(emittersByOrder.keySet())) {
            CopyOnWriteArraySet<SseEmitter> emitters = emittersByOrder.remove(orderId);
            if (emitters != null) {
                for (SseEmitter emitter : emitters) {
                    try {
                        emitter.complete();
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        ordersByRider.clear();
        riderByOrder.clear();
        offlineNotifiedRiders.clear();
        for (ExecutorService executor : stripeExecutors) {
            executor.shutdownNow();
        }
    }

    private boolean submitForEmitter(SseEmitter emitter, Runnable task) {
        int stripe = (System.identityHashCode(emitter) & 0x7fffffff) % STRIPE_COUNT;
        try {
            stripeExecutors[stripe].execute(task);
            return true;
        } catch (RejectedExecutionException ex) {
            log.warn("SSE delivery stripe {} queue full; dropping event", stripe);
            return false;
        }
    }

    private void deliverSingle(UUID orderId, SseEmitter emitter, String eventName, Object payload) {
        try {
            emitter.send(SseEmitter.event().name(eventName).data(payload));
        } catch (IOException | IllegalStateException ex) {
            removeEmitter(orderId, emitter, null);
        }
    }

    private void cleanupRiderLinkForOrder(UUID orderId) {
        UUID riderId = riderByOrder.remove(orderId);
        if (riderId != null) {
            unlinkOrderFromRider(riderId, orderId);
        }
    }

    private void unlinkOrderFromRider(UUID riderId, UUID orderId) {
        ordersByRider.computeIfPresent(riderId, (id, orders) -> {
            orders.remove(orderId);
            if (orders.isEmpty()) {
                offlineNotifiedRiders.remove(riderId);
                return null;
            }
            return orders;
        });
    }
}
