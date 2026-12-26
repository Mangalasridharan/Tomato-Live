package com.tomato_live.backend.services;

import com.tomato_live.backend.models.DelayReason;
import com.tomato_live.backend.models.OrderStatus;
import com.tomato_live.backend.models.PaymentStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;

/**
 * Deterministic operational delay classification.
 * Thresholds are configurable project defaults, not official competition rules.
 *
 * Conservative timestamp policy:
 * - Order has no dedicated acceptedAt column, so ACCEPTED returns UNKNOWN
 *   rather than falsely claiming ON_TIME or blaming the restaurant using createdAt.
 * - PICKED_UP with null pickedUpAt returns UNKNOWN rather than falsely claiming ON_TIME.
 * - Redis unavailability (riderOnline == null) is NEVER classified as RIDER_OFFLINE.
 */
@Service
public class DelayClassificationService {

    private final long expiredOfferThreshold;
    private final long deliveryDelayMinutes;

    public DelayClassificationService(
            @Value("${app.ai.support.expired-offer-threshold:3}") long expiredOfferThreshold,
            @Value("${app.ai.support.delivery-delay-minutes:45}") long deliveryDelayMinutes
    ) {
        if (expiredOfferThreshold < 1) {
            throw new IllegalArgumentException("app.ai.support.expired-offer-threshold must be at least 1");
        }
        if (deliveryDelayMinutes < 1) {
            throw new IllegalArgumentException("app.ai.support.delivery-delay-minutes must be at least 1");
        }
        this.expiredOfferThreshold = expiredOfferThreshold;
        this.deliveryDelayMinutes = deliveryDelayMinutes;
    }

    public DelayReason classify(
            OrderStatus orderStatus,
            PaymentStatus paymentStatus,
            boolean riderAssigned,
            Boolean riderOnline,
            int expiredOfferCount,
            Instant pickedUpAt,
            Instant now
    ) {
        if (orderStatus == null || now == null) {
            return DelayReason.UNKNOWN;
        }
        if (orderStatus == OrderStatus.CANCELLED) {
            return DelayReason.CANCELLED;
        }
        if (orderStatus == OrderStatus.DELIVERED) {
            return DelayReason.DELIVERED;
        }
        if (paymentStatus == PaymentStatus.FAILED) {
            return DelayReason.PAYMENT_FAILED;
        }
        if (paymentStatus != PaymentStatus.PAID) {
            return DelayReason.PAYMENT_PENDING;
        }

        return switch (orderStatus) {
            case PLACED -> DelayReason.AWAITING_RESTAURANT;
            // No dedicated acceptedAt timestamp exists on Order; do not fabricate timing or blame createdAt
            case ACCEPTED -> DelayReason.UNKNOWN;
            case READY -> {
                if (!riderAssigned) {
                    yield expiredOfferCount >= expiredOfferThreshold
                            ? DelayReason.RIDER_UNAVAILABLE
                            : DelayReason.WAITING_FOR_RIDER;
                }
                if (Boolean.FALSE.equals(riderOnline)) {
                    yield DelayReason.RIDER_OFFLINE;
                }
                yield DelayReason.AWAITING_PICKUP;
            }
            case PICKED_UP -> {
                if (Boolean.FALSE.equals(riderOnline)) {
                    yield DelayReason.RIDER_OFFLINE;
                }
                if (pickedUpAt == null) {
                    yield DelayReason.UNKNOWN;
                }
                long elapsedMinutes = Duration.between(pickedUpAt, now).toMinutes();
                yield elapsedMinutes > deliveryDelayMinutes
                        ? DelayReason.DELIVERY_DELAY
                        : DelayReason.ON_TIME;
            }
            default -> DelayReason.UNKNOWN;
        };
    }

    public String explainForCustomer(DelayReason reason) {
        if (reason == null) {
            return "We do not have enough information to explain the current status right now.";
        }
        return switch (reason) {
            case PAYMENT_PENDING -> "Payment confirmation is still pending.";
            case PAYMENT_FAILED -> "The payment for this order failed.";
            case AWAITING_RESTAURANT -> "Your order has been paid and is waiting for the restaurant to accept it.";
            case RESTAURANT_DELAY -> "The restaurant is taking longer than expected to prepare your order.";
            case WAITING_FOR_RIDER -> "Your food is ready and we are searching for an available delivery rider.";
            case RIDER_UNAVAILABLE -> "Your food is ready, but multiple rider offers expired without acceptance. We are continuing to search.";
            case AWAITING_PICKUP -> "A rider has been assigned to your order. Pickup is pending.";
            case RIDER_OFFLINE -> "Your assigned rider's live location is temporarily offline.";
            case DELIVERY_DELAY -> "The delivery is taking longer than the expected transit window.";
            case ON_TIME -> "Your order is progressing normally.";
            case DELIVERED -> "Your order has been delivered.";
            case CANCELLED -> "Your order has been cancelled.";
            case UNKNOWN -> "Timing information is currently insufficient to confirm whether the order is delayed.";
        };
    }
}
