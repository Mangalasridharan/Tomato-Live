package com.tomato_live.backend.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Request payload for generating isolated evaluation actors")
public record EvaluationRequest(
        @Schema(description = "Number of rider actors to create (0-500)", example = "100")
        Integer riders,
        @Schema(description = "Number of restaurant actors to create (0-500)", example = "10")
        Integer restaurants,
        @Schema(description = "Number of customer actors to create (0-500)", example = "20")
        Integer customers,
        @Schema(description = "Center coordinate near which evaluation restaurants are placed")
        Location near,
        @JsonProperty("rider_capacity")
        @Schema(name = "rider_capacity", description = "Maximum concurrent active orders per generated rider (1-20)", example = "2")
        Integer riderCapacity
) {
    public record Location(
            @Schema(description = "Latitude in degrees", example = "12.9716")
            Double lat,
            @Schema(description = "Longitude in degrees", example = "77.5946")
            Double lng
    ) {
    }
}
