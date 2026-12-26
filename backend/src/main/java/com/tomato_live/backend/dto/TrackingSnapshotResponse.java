package com.tomato_live.backend.dto;

import com.tomato_live.backend.models.DispatchStatus;
import com.tomato_live.backend.models.OrderStatus;
import com.tomato_live.backend.models.PaymentStatus;

import java.time.Instant;
import java.util.UUID;

public record TrackingSnapshotResponse(
        UUID orderId,
        OrderStatus status,
        PaymentStatus paymentStatus,
        DispatchStatus dispatchStatus,
        RestaurantInfo restaurant,
        RiderInfo rider,
        Coordinate deliveryLocation,
        Long etaSeconds,
        Instant estimatedDeliveryAt,
        Instant timestamp
) {
    public record RestaurantInfo(
            UUID id,
            String name,
            double lat,
            double lng
    ) {
    }

    public record RiderInfo(
            UUID id,
            Double lat,
            Double lng,
            boolean online,
            Instant updatedAt
    ) {
    }

    public record Coordinate(
            double lat,
            double lng
    ) {
    }
}
