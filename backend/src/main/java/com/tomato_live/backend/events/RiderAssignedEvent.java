package com.tomato_live.backend.events;

import com.tomato_live.backend.models.DispatchStatus;

import java.time.Instant;
import java.util.UUID;

public record RiderAssignedEvent(
        UUID orderId,
        UUID riderId,
        DispatchStatus dispatchStatus,
        Instant timestamp
) {
}
