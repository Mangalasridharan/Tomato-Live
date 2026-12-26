package com.tomato_live.backend.dto;

import java.time.Instant;
import java.util.UUID;

public record DispatchEvent(
        String eventType,
        UUID orderId,
        UUID offerId,
        double radiusKm,
        int retryCount,
        int generation,
        Instant occurredAt
) {
    public static final String TYPE_DISPATCH_ORDER = "DISPATCH_ORDER";
    public static final String TYPE_DISPATCH_EXPIRY = "DISPATCH_EXPIRY";
}
