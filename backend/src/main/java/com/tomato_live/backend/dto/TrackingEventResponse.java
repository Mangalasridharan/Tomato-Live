package com.tomato_live.backend.dto;

import com.tomato_live.backend.models.DispatchStatus;
import com.tomato_live.backend.models.OrderStatus;

import java.time.Instant;
import java.util.UUID;

public final class TrackingEventResponse {

    private TrackingEventResponse() {
    }

    public record OrderStatusPayload(
            UUID orderId,
            OrderStatus status,
            Instant timestamp
    ) {
    }

    public record RiderAssignedPayload(
            UUID orderId,
            UUID riderId,
            DispatchStatus dispatchStatus,
            Instant timestamp
    ) {
    }

    public record RiderLocationPayload(
            UUID orderId,
            UUID riderId,
            double lat,
            double lng,
            Instant updatedAt
    ) {
    }

    public record EtaUpdatedPayload(
            UUID orderId,
            Long etaSeconds,
            Instant estimatedDeliveryAt,
            Instant timestamp
    ) {
    }

    public record RiderOfflinePayload(
            UUID orderId,
            UUID riderId,
            Instant timestamp
    ) {
    }

    public record HeartbeatPayload(
            Instant timestamp
    ) {
    }

    public record TrackingCompletedPayload(
            UUID orderId,
            OrderStatus status,
            Instant timestamp
    ) {
    }
}
