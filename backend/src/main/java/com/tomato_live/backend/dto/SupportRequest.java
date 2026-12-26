package com.tomato_live.backend.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

@Schema(description = "Customer support question scoped to an owned order")
public record SupportRequest(
        @Schema(description = "Owned order UUID", example = "44444444-4444-4444-4444-444444444444")
        UUID orderId,
        @Schema(description = "Customer question (max 500 characters)", example = "Why is my order late?")
        String question
) {
}
