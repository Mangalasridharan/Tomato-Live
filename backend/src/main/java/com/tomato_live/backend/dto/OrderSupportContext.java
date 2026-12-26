package com.tomato_live.backend.dto;

import com.tomato_live.backend.models.DelayReason;
import com.tomato_live.backend.models.DispatchStatus;
import com.tomato_live.backend.models.OrderStatus;
import com.tomato_live.backend.models.PaymentStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Immutable, customer-safe snapshot of authoritative order facts for one support request.
 * Never holds JPA entities, credentials, webhook secrets, exact coordinates, or raw addresses.
 */
public record OrderSupportContext(
        UUID orderId,
        OrderStatus orderStatus,
        PaymentStatus paymentStatus,
        DispatchStatus dispatchStatus,
        String restaurantName,
        BigDecimal total,
        Instant createdAt,
        Instant readyAt,
        Instant assignedAt,
        Instant pickedUpAt,
        Instant deliveredAt,
        boolean riderAssigned,
        Boolean riderOnline,
        boolean liveLocationAvailable,
        int expiredOfferCount,
        boolean pendingOffer,
        Long etaSeconds,
        Instant estimatedDeliveryAt,
        DelayReason delayReason,
        Instant observedAt
) {
}
