package com.tomato_live.backend.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tomato_live.backend.models.DispatchStatus;
import com.tomato_live.backend.models.OfferStatus;
import com.tomato_live.backend.models.OrderStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

@Schema(description = "Response returned after atomically accepting a dispatch offer")
public record OfferAcceptResponse(
        @JsonProperty("offer_id")
        @Schema(name = "offer_id", example = "55555555-5555-5555-5555-555555555555")
        UUID offerId,
        @JsonProperty("order_id")
        @Schema(name = "order_id", example = "44444444-4444-4444-4444-444444444444")
        UUID orderId,
        @JsonProperty("rider_id")
        @Schema(name = "rider_id", example = "11111111-1111-1111-1111-111111111111")
        UUID riderId,
        @Schema(example = "ACCEPTED")
        OfferStatus status,
        @Schema(description = "Remains READY until PICKED_UP transition", example = "READY")
        OrderStatus orderStatus,
        @Schema(example = "ASSIGNED")
        DispatchStatus dispatchStatus
) {
}
