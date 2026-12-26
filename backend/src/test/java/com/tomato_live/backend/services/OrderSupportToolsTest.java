package com.tomato_live.backend.services;

import com.tomato_live.backend.dto.OrderSupportContext;
import com.tomato_live.backend.models.DelayReason;
import com.tomato_live.backend.models.DispatchStatus;
import com.tomato_live.backend.models.OrderStatus;
import com.tomato_live.backend.models.PaymentStatus;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.annotation.Tool;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class OrderSupportToolsTest {

    @Test
    void allToolMethodsAreAnnotatedReadOnlyAndAcceptNoIdentityArgs() {
        var toolMethods = Arrays.stream(OrderSupportTools.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(Tool.class))
                .toList();

        assertEquals(5, toolMethods.size());
        for (Method m : toolMethods) {
            assertEquals(0, m.getParameterCount(),
                    "Tool " + m.getName() + " must not accept arbitrary orderId/customerId from the model");
        }
    }

    @Test
    void toolsReturnAuthoritativeDataAndTrackInvocations() {
        Instant now = Instant.now();
        OrderSupportContext context = new OrderSupportContext(
                UUID.randomUUID(),
                OrderStatus.READY,
                PaymentStatus.PAID,
                DispatchStatus.SEARCHING,
                "Spice Route",
                new BigDecimal("450.00"),
                now.minusSeconds(600),
                now.minusSeconds(60),
                null,
                null,
                null,
                false,
                null,
                false,
                2,
                false,
                null,
                null,
                DelayReason.WAITING_FOR_RIDER,
                now
        );

        OrderSupportTools tools = new OrderSupportTools(context, new DelayClassificationService(3, 45));

        var orderStatus = tools.getOrderStatus();
        var paymentStatus = tools.getPaymentStatus();
        var dispatchStatus = tools.getDispatchStatus();
        var deliveryEstimate = tools.getDeliveryEstimate();
        var delayReason = tools.getDelayReason();

        assertEquals(OrderStatus.READY, orderStatus.status());
        assertTrue(paymentStatus.paid());
        assertEquals(0, new BigDecimal("450.00").compareTo(paymentStatus.total()));
        assertTrue(dispatchStatus.searching());
        assertEquals(2, dispatchStatus.expiredOfferCount());
        assertFalse(deliveryEstimate.etaAvailable());
        assertEquals(DelayReason.WAITING_FOR_RIDER, delayReason.delayReason());

        assertEquals(5, tools.getInvocationCount());
        assertEquals(5, tools.getInvokedToolNames().size());
        assertTrue(tools.wasInvoked("getPaymentStatus"));
        assertTrue(tools.wasInvoked("getOrderStatus"));
    }

    @Test
    void enforcesMaxToolInvocationLimitPerRequest() {
        Instant now = Instant.now();
        OrderSupportContext context = new OrderSupportContext(
                UUID.randomUUID(), OrderStatus.PLACED, PaymentStatus.PENDING, DispatchStatus.NOT_STARTED,
                "Spice Route", new BigDecimal("200.00"), now, null, null, null, null,
                false, null, false, 0, false, null, null, DelayReason.PAYMENT_PENDING, now
        );
        OrderSupportTools tools = new OrderSupportTools(context, new DelayClassificationService(3, 45));

        for (int i = 0; i < OrderSupportTools.MAX_INVOCATIONS_PER_REQUEST; i++) {
            tools.getOrderStatus();
        }
        assertThrows(IllegalStateException.class, tools::getOrderStatus);
    }
}
