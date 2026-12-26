package com.tomato_live.backend.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.UUID;

@Schema(description = "Signed payment provider webhook event payload")
public record PaymentWebhookRequest(
        @Schema(description = "Unique external event identifier used for idempotency", example = "evt_example_123")
        String id,
        @Schema(description = "Supported payment event type", example = "payment.succeeded")
        String type,
        @Schema(description = "Nested payment event data")
        PaymentData data
) {
    public record PaymentData(
            @JsonProperty("order_id")
            @Schema(name = "order_id", description = "Target order UUID", example = "44444444-4444-4444-4444-444444444444")
            UUID orderId,
            @Schema(description = "Exact payment amount matching the server-calculated order total", example = "450.00")
            BigDecimal amount
    ) {
    }
}
