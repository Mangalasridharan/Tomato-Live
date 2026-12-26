package com.tomato_live.backend.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.UUID;

@Schema(description = "Active unexpired dispatch offers for the authenticated rider")
public record RiderOffersResponse(
        List<OfferItem> offers
) {
    public record OfferItem(
            @JsonProperty("offer_id")
            @Schema(name = "offer_id", description = "Dispatch offer UUID", example = "55555555-5555-5555-5555-555555555555")
            UUID offerId,
            @JsonProperty("order_id")
            @Schema(name = "order_id", description = "Order UUID associated with this offer", example = "44444444-4444-4444-4444-444444444444")
            UUID orderId
    ) {
    }
}
