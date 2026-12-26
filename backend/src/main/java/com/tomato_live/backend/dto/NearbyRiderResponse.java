package com.tomato_live.backend.dto;

import java.util.UUID;

public record NearbyRiderResponse(
        UUID riderId,
        double distanceMeters,
        int availableCapacity
) {
}
