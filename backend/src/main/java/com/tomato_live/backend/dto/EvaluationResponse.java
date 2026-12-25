package com.tomato_live.backend.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.UUID;

@Schema(description = "Generated evaluation actors with profile IDs and bearer JWT tokens")
public record EvaluationResponse(
        List<RiderActor> riders,
        List<RestaurantActor> restaurants,
        List<CustomerActor> customers
) {
    public record RiderActor(
            @Schema(description = "Rider profile UUID (Rider.id, not User.id)", example = "11111111-1111-1111-1111-111111111111")
            UUID id,
            @Schema(description = "JWT bearer token for the rider's User account", example = "<jwt-token>")
            String token,
            @Schema(description = "Configured delivery capacity", example = "2")
            int capacity
    ) {
    }

    public record RestaurantActor(
            @Schema(description = "Restaurant profile UUID (Restaurant.id, not User.id)", example = "22222222-2222-2222-2222-222222222222")
            UUID id,
            @Schema(description = "JWT bearer token for the restaurant owner's User account", example = "<jwt-token>")
            String token
    ) {
    }

    public record CustomerActor(
            @Schema(description = "Customer user UUID (User.id)", example = "33333333-3333-3333-3333-333333333333")
            UUID id,
            @Schema(description = "JWT bearer token for the customer's User account", example = "<jwt-token>")
            String token
    ) {
    }
}
