package com.tomato_live.backend.events;

import com.tomato_live.backend.models.OrderStatus;

import java.time.Instant;
import java.util.UUID;

public record OrderStatusChangedEvent(
        UUID orderId,
        OrderStatus status,
        Instant timestamp
) {
}
