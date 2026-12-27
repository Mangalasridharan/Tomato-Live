package com.tomato_live.backend.services;

import com.tomato_live.backend.dto.OrderSupportContext;
import com.tomato_live.backend.models.DelayReason;
import com.tomato_live.backend.models.DispatchStatus;
import com.tomato_live.backend.models.OrderStatus;
import com.tomato_live.backend.models.PaymentStatus;
import org.springframework.ai.tool.annotation.Tool;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Request-scoped, read-only Spring AI tools bound strictly to ONE already-authorized OrderSupportContext.
 *
 * Security invariants:
 * - Never a singleton Spring bean.
 * - Accepts NO customerId or orderId arguments from the model.
 * - Enforces a bounded per-request tool invocation cap (MAX_INVOCATIONS_PER_REQUEST).
 * - Cannot access repositories, execute SQL, invoke URLs, or mutate state.
 */
public class OrderSupportTools {

    public static final int MAX_INVOCATIONS_PER_REQUEST = 8;

    private final OrderSupportContext context;
    private final DelayClassificationService delayClassificationService;
    private final AtomicInteger invocationCount = new AtomicInteger(0);
    private final List<String> invokedToolNames = new CopyOnWriteArrayList<>();

    public OrderSupportTools(
            OrderSupportContext context,
            DelayClassificationService delayClassificationService
    ) {
        this.context = context;
        this.delayClassificationService = delayClassificationService;
    }

    public int getInvocationCount() {
        return invocationCount.get();
    }

    public List<String> getInvokedToolNames() {
        return List.copyOf(invokedToolNames);
    }

    public boolean wasInvoked(String toolName) {
        return invokedToolNames.contains(toolName);
    }

    private void recordInvocation(String toolName) {
        int current = invocationCount.incrementAndGet();
        if (current > MAX_INVOCATIONS_PER_REQUEST) {
            throw new IllegalStateException("Maximum tool invocation limit exceeded for this support request");
        }
        invokedToolNames.add(toolName);
    }

    @Tool(description = "Get the current order status, restaurant name, and lifecycle timestamps for the authorized order.")
    public OrderStatusResult getOrderStatus() {
        recordInvocation("getOrderStatus");
        return new OrderStatusResult(
                context.orderStatus(),
                context.restaurantName(),
                context.createdAt(),
                context.readyAt(),
                context.assignedAt(),
                context.pickedUpAt(),
                context.deliveredAt()
        );
    }

    @Tool(description = "Get the payment status, whether payment succeeded, and the order total for the authorized order.")
    public PaymentStatusResult getPaymentStatus() {
        recordInvocation("getPaymentStatus");
        return new PaymentStatusResult(
                context.paymentStatus(),
                context.paymentStatus() == PaymentStatus.PAID,
                context.total()
        );
    }

    @Tool(description = "Get the delivery dispatch state, rider assignment status, and offer search progress for the authorized order.")
    public DispatchStatusResult getDispatchStatus() {
        recordInvocation("getDispatchStatus");
        return new DispatchStatusResult(
                context.dispatchStatus(),
                context.riderAssigned(),
                context.dispatchStatus() == DispatchStatus.SEARCHING,
                context.pendingOffer(),
                context.expiredOfferCount()
        );
    }

    @Tool(description = "Get the estimated delivery time, remaining ETA in seconds, and whether live tracking is available for the authorized order.")
    public DeliveryEstimateResult getDeliveryEstimate() {
        recordInvocation("getDeliveryEstimate");
        return new DeliveryEstimateResult(
                context.etaSeconds() != null && context.etaSeconds() > 0,
                context.etaSeconds(),
                context.estimatedDeliveryAt(),
                context.riderOnline(),
                context.liveLocationAvailable()
        );
    }

    @Tool(description = "Get the deterministic delay classification and customer-safe explanation for the authorized order.")
    public DelayReasonResult getDelayReason() {
        recordInvocation("getDelayReason");
        DelayReason reason = context.delayReason();
        boolean delayed = reason == DelayReason.RESTAURANT_DELAY
                || reason == DelayReason.RIDER_UNAVAILABLE
                || reason == DelayReason.RIDER_OFFLINE
                || reason == DelayReason.DELIVERY_DELAY;
        return new DelayReasonResult(
                reason,
                delayClassificationService.explainForCustomer(reason),
                delayed
        );
    }

    public record OrderStatusResult(
            OrderStatus status,
            String restaurantName,
            Instant createdAt,
            Instant readyAt,
            Instant assignedAt,
            Instant pickedUpAt,
            Instant deliveredAt
    ) {
    }

    public record PaymentStatusResult(
            PaymentStatus paymentStatus,
            boolean paid,
            BigDecimal total
    ) {
    }

    public record DispatchStatusResult(
            DispatchStatus dispatchStatus,
            boolean riderAssigned,
            boolean searching,
            boolean pendingOffer,
            int expiredOfferCount
    ) {
    }

    public record DeliveryEstimateResult(
            boolean etaAvailable,
            Long etaSeconds,
            Instant estimatedDeliveryAt,
            Boolean riderOnline,
            boolean liveTrackingAvailable
    ) {
    }

    public record DelayReasonResult(
            DelayReason delayReason,
            String explanation,
            boolean delayed
    ) {
    }
}
