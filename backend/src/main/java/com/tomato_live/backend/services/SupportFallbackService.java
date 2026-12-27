package com.tomato_live.backend.services;

import com.tomato_live.backend.dto.OrderSupportContext;
import com.tomato_live.backend.dto.SupportIntent;
import com.tomato_live.backend.models.DelayReason;
import com.tomato_live.backend.models.OrderStatus;
import com.tomato_live.backend.models.PaymentStatus;
import org.springframework.stereotype.Service;

/**
 * Deterministic, server-side factual renderer for both AI-classified intents
 * and fallback responses. All factual values come strictly from OrderSupportContext,
 * making fabricated order statuses, payments, rider assignments, or ETAs impossible.
 */
@Service
public class SupportFallbackService {

    public String buildAnswer(OrderSupportContext ctx) {
        return buildAnswerForIntent(ctx, SupportIntent.ORDER_STATUS);
    }

    public String buildAnswerForIntent(OrderSupportContext ctx, SupportIntent intent) {
        if (ctx == null || ctx.orderStatus() == null) {
            return "We are unable to retrieve your order status right now.";
        }
        SupportIntent resolved = intent != null ? intent : SupportIntent.ORDER_STATUS;

        return switch (resolved) {
            case UNSUPPORTED ->
                    "I can only help with questions about your order status, payment, rider assignment, delivery estimate, or delays.";
            case PAYMENT_STATUS -> renderPaymentAnswer(ctx);
            case RIDER_ASSIGNMENT -> renderRiderAssignmentAnswer(ctx);
            case DELIVERY_ESTIMATE -> renderDeliveryEstimateAnswer(ctx);
            case DELAY_REASON -> renderDelayReasonAnswer(ctx);
            case CANCELLATION_STATUS -> renderCancellationAnswer(ctx);
            case ORDER_STATUS, GENERAL_ORDER_HELP -> renderOrderStatusAnswer(ctx);
        };
    }

    private String renderPaymentAnswer(OrderSupportContext ctx) {
        if (ctx.paymentStatus() == PaymentStatus.PAID) {
            return "Payment for your order of " + formatTotal(ctx) + " has been confirmed (PAID).";
        }
        if (ctx.paymentStatus() == PaymentStatus.FAILED) {
            return "Payment for your order failed. The restaurant cannot accept the order until payment succeeds.";
        }
        if (ctx.paymentStatus() == PaymentStatus.REFUNDED) {
            return "Payment for your order has been refunded.";
        }
        return "Payment for your order is still pending confirmation. The restaurant can accept it after payment is confirmed.";
    }

    private String renderRiderAssignmentAnswer(OrderSupportContext ctx) {
        if (ctx.orderStatus() == OrderStatus.DELIVERED) {
            return "Your order has already been delivered.";
        }
        if (ctx.orderStatus() == OrderStatus.CANCELLED) {
            return "Your order has been cancelled, so no delivery rider is assigned.";
        }
        if (!ctx.riderAssigned()) {
            if (ctx.orderStatus() == OrderStatus.READY) {
                return "No rider has been assigned yet. Your food is ready and we are currently searching for an available rider near the restaurant.";
            }
            return "No rider has been assigned to your order yet.";
        }
        if (Boolean.FALSE.equals(ctx.riderOnline())) {
            return "A rider has been assigned to your order, but their live location is temporarily unavailable.";
        }
        if (ctx.orderStatus() == OrderStatus.PICKED_UP) {
            return "A rider has been assigned and has already picked up your order.";
        }
        return "A rider has been assigned to your order. Pickup is pending.";
    }

    private String renderDeliveryEstimateAnswer(OrderSupportContext ctx) {
        return switch (ctx.orderStatus()) {
            case DELIVERED -> "Your order has been delivered.";
            case CANCELLED -> "Your order has been cancelled, so there is no delivery estimate.";
            case PLACED -> {
                if (ctx.paymentStatus() == PaymentStatus.FAILED) {
                    yield "Payment for your order failed. The restaurant cannot accept the order until payment succeeds, so there is no delivery estimate.";
                }
                if (ctx.paymentStatus() != PaymentStatus.PAID) {
                    yield "Your order has been placed and is awaiting payment confirmation. The restaurant cannot accept the order until payment is confirmed, so a delivery estimate is not yet available.";
                }
                yield "Your order has been paid and is waiting for the restaurant to accept it. A reliable delivery estimate is not available yet.";
            }
            case ACCEPTED -> "The restaurant has accepted your order and is preparing your food."
                    + formatDeliveryEstimateSuffix(ctx);
            case READY -> {
                if (!ctx.riderAssigned()) {
                    if (ctx.delayReason() == DelayReason.RIDER_UNAVAILABLE) {
                        yield "Your food is ready, but previous rider offers expired without acceptance. We are continuing to search for an available rider, so a reliable delivery estimate is not available yet.";
                    }
                    yield "Your food is ready and we are currently searching for an available rider near the restaurant. A reliable delivery estimate is not available yet.";
                }
                if (Boolean.FALSE.equals(ctx.riderOnline())) {
                    yield "A rider has been assigned to your order. Pickup is pending, but the rider's live location is temporarily unavailable, so we cannot provide a reliable live arrival estimate right now.";
                }
                yield "A rider has been assigned to your order. Pickup is pending." + formatDeliveryEstimateSuffix(ctx);
            }
            case PICKED_UP -> {
                if (Boolean.FALSE.equals(ctx.riderOnline())) {
                    yield "Your rider has picked up your order and delivery is underway, but live location is temporarily unavailable, so we cannot provide a reliable live arrival estimate right now.";
                }
                yield "Your rider has picked up your order and delivery is underway."
                        + formatDeliveryEstimateSuffix(ctx);
            }
        };
    }

    private String formatDeliveryEstimateSuffix(OrderSupportContext ctx) {
        if (ctx.etaSeconds() == null || ctx.etaSeconds() <= 0) {
            return " A reliable delivery time estimate is not available yet.";
        }
        long minutes = Math.max(1L, Math.round(ctx.etaSeconds() / 60.0));
        return " Estimated delivery time is approximately " + minutes
                + (minutes == 1 ? " minute." : " minutes.") + " This is an estimate, not a guarantee.";
    }

    private String renderDelayReasonAnswer(OrderSupportContext ctx) {
        if (ctx.delayReason() == null) {
            return "We do not have enough information to determine a delay reason right now.";
        }
        return switch (ctx.delayReason()) {
            case PAYMENT_PENDING -> "Your order is waiting for payment confirmation before the restaurant can accept it.";
            case PAYMENT_FAILED -> "The payment for this order failed.";
            case AWAITING_RESTAURANT -> "Your order has been paid and is waiting for the restaurant to accept it.";
            case RESTAURANT_DELAY -> "The restaurant is taking longer than expected to prepare your order.";
            case WAITING_FOR_RIDER -> "Your food is ready and we are currently searching for an available rider near the restaurant.";
            case RIDER_UNAVAILABLE -> "Your food is ready, but previous rider offers expired without acceptance. We are continuing to search for an available rider.";
            case AWAITING_PICKUP -> "A rider has been assigned to your order. Pickup is pending.";
            case RIDER_OFFLINE -> "Your assigned rider's live location is temporarily unavailable.";
            case DELIVERY_DELAY -> "Your rider has picked up your order and delivery is taking longer than the expected transit window.";
            case ON_TIME -> "Your order is progressing normally.";
            case DELIVERED -> "Your order has been delivered.";
            case CANCELLED -> "Your order has been cancelled.";
            case UNKNOWN -> ctx.orderStatus() == OrderStatus.ACCEPTED
                    ? "The restaurant has accepted your order and is preparing your food, though an acceptance timestamp is unavailable to determine if preparation is delayed."
                    : "Timing information is currently insufficient to confirm whether your order is delayed.";
        };
    }

    private String renderCancellationAnswer(OrderSupportContext ctx) {
        if (ctx.orderStatus() == OrderStatus.CANCELLED) {
            return "Your order has been cancelled.";
        }
        return "Your order has not been cancelled. Its current status is " + ctx.orderStatus() + ".";
    }

    private String renderOrderStatusAnswer(OrderSupportContext ctx) {
        return switch (ctx.orderStatus()) {
            case DELIVERED -> "Your order has been delivered.";
            case CANCELLED -> "Your order has been cancelled.";
            case PLACED -> {
                if (ctx.paymentStatus() == PaymentStatus.FAILED) {
                    yield "The payment for your order failed, so the restaurant cannot accept it yet.";
                }
                if (ctx.paymentStatus() != PaymentStatus.PAID) {
                    yield "Your order has been placed and is awaiting payment confirmation. The restaurant can accept it after payment is confirmed.";
                }
                yield "Your order has been paid and is waiting for the restaurant to accept it.";
            }
            case ACCEPTED -> "The restaurant has accepted your order and is preparing your food." + formatEtaSuffix(ctx);
            case READY -> {
                if (!ctx.riderAssigned()) {
                    if (ctx.delayReason() == DelayReason.RIDER_UNAVAILABLE) {
                        yield "Your food is ready, but previous rider offers expired without acceptance. We are continuing to search for an available rider.";
                    }
                    yield "Your food is ready. We are currently looking for an available rider near the restaurant.";
                }
                if (Boolean.FALSE.equals(ctx.riderOnline())) {
                    yield "Your food is ready and a rider is assigned, but their live location is temporarily unavailable.";
                }
                yield "A rider has been assigned to your order. Pickup is pending." + formatEtaSuffix(ctx);
            }
            case PICKED_UP -> {
                if (Boolean.FALSE.equals(ctx.riderOnline())) {
                    yield "Your rider has picked up your order, but live location is temporarily unavailable.";
                }
                if (ctx.delayReason() == DelayReason.DELIVERY_DELAY) {
                    yield "Your rider has picked up your order and delivery is taking longer than expected." + formatEtaSuffix(ctx);
                }
                yield "Your rider has picked up your order." + formatEtaSuffix(ctx);
            }
        };
    }

    private String formatTotal(OrderSupportContext ctx) {
        return ctx.total() != null ? ctx.total().toPlainString() : "the order amount";
    }

    private String formatEtaSuffix(OrderSupportContext ctx) {
        if (ctx.etaSeconds() == null || ctx.etaSeconds() <= 0) {
            return "";
        }
        long minutes = Math.max(1L, Math.round(ctx.etaSeconds() / 60.0));
        return " Estimated delivery time is approximately " + minutes + (minutes == 1 ? " minute." : " minutes.");
    }
}
