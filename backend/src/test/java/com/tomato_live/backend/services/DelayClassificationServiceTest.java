package com.tomato_live.backend.services;

import com.tomato_live.backend.models.DelayReason;
import com.tomato_live.backend.models.OrderStatus;
import com.tomato_live.backend.models.PaymentStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class DelayClassificationServiceTest {

    private DelayClassificationService service;
    private Instant now;

    @BeforeEach
    void setUp() {
        service = new DelayClassificationService(3, 45);
        now = Instant.now();
    }

    @Test
    void terminalAndPaymentStatesTakeHighestPriority() {
        assertEquals(DelayReason.CANCELLED,
                service.classify(OrderStatus.CANCELLED, PaymentStatus.PAID, true, true, 5, null, now));
        assertEquals(DelayReason.DELIVERED,
                service.classify(OrderStatus.DELIVERED, PaymentStatus.PAID, true, true, 0, null, now));
        assertEquals(DelayReason.PAYMENT_FAILED,
                service.classify(OrderStatus.PLACED, PaymentStatus.FAILED, false, null, 0, null, now));
        assertEquals(DelayReason.PAYMENT_PENDING,
                service.classify(OrderStatus.PLACED, PaymentStatus.PENDING, false, null, 0, null, now));
    }

    @Test
    void placedAndAcceptedOrdersClassifyDeterministically() {
        assertEquals(DelayReason.AWAITING_RESTAURANT,
                service.classify(OrderStatus.PLACED, PaymentStatus.PAID, false, null, 0, null, now));
        // No acceptedAt column on Order -> conservatively UNKNOWN (never falsely ON_TIME or blaming createdAt)
        assertEquals(DelayReason.UNKNOWN,
                service.classify(OrderStatus.ACCEPTED, PaymentStatus.PAID, false, null, 0, null, now));
    }

    @Test
    void readyOrderDistinguishesWaitingUnavailableOfflineAndAwaitingPickup() {
        assertEquals(DelayReason.WAITING_FOR_RIDER,
                service.classify(OrderStatus.READY, PaymentStatus.PAID, false, null, 1, null, now));
        assertEquals(DelayReason.RIDER_UNAVAILABLE,
                service.classify(OrderStatus.READY, PaymentStatus.PAID, false, null, 3, null, now));
        assertEquals(DelayReason.RIDER_OFFLINE,
                service.classify(OrderStatus.READY, PaymentStatus.PAID, true, Boolean.FALSE, 0, null, now));
        // Redis failure (riderOnline == null) must NOT be classified as confirmed RIDER_OFFLINE
        assertEquals(DelayReason.AWAITING_PICKUP,
                service.classify(OrderStatus.READY, PaymentStatus.PAID, true, null, 0, null, now));
        assertEquals(DelayReason.AWAITING_PICKUP,
                service.classify(OrderStatus.READY, PaymentStatus.PAID, true, Boolean.TRUE, 0, null, now));
    }

    @Test
    void pickedUpOrderDetectsDeliveryDelayAndRedisUnknownSafety() {
        assertEquals(DelayReason.ON_TIME,
                service.classify(OrderStatus.PICKED_UP, PaymentStatus.PAID, true, Boolean.TRUE, 0, now.minusSeconds(600), now));
        assertEquals(DelayReason.DELIVERY_DELAY,
                service.classify(OrderStatus.PICKED_UP, PaymentStatus.PAID, true, Boolean.TRUE, 0, now.minusSeconds(46 * 60), now));
        assertEquals(DelayReason.RIDER_OFFLINE,
                service.classify(OrderStatus.PICKED_UP, PaymentStatus.PAID, true, Boolean.FALSE, 0, now.minusSeconds(600), now));
        // Redis failure (null) -> NOT classified as RIDER_OFFLINE
        assertEquals(DelayReason.ON_TIME,
                service.classify(OrderStatus.PICKED_UP, PaymentStatus.PAID, true, null, 0, now.minusSeconds(600), now));
        // Missing pickedUpAt -> conservatively UNKNOWN (never falsely ON_TIME)
        assertEquals(DelayReason.UNKNOWN,
                service.classify(OrderStatus.PICKED_UP, PaymentStatus.PAID, true, Boolean.TRUE, 0, null, now));
    }

    @Test
    void nullStatusReturnsUnknown() {
        assertEquals(DelayReason.UNKNOWN,
                service.classify(null, PaymentStatus.PAID, false, null, 0, null, now));
    }
}
