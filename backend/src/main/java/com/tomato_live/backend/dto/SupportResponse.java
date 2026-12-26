package com.tomato_live.backend.dto;

import com.tomato_live.backend.models.DelayReason;
import com.tomato_live.backend.models.DispatchStatus;
import com.tomato_live.backend.models.OrderStatus;
import com.tomato_live.backend.models.PaymentStatus;

import java.time.Instant;
import java.util.UUID;

public record SupportResponse(
        UUID orderId,
        String question,
        String answer,
        OrderStatus orderStatus,
        PaymentStatus paymentStatus,
        DispatchStatus dispatchStatus,
        DelayReason delayReason,
        Long etaSeconds,
        Instant estimatedDeliveryAt,
        boolean aiGenerated,
        Instant timestamp
) {
}
