package com.tomato_live.backend.services;

import com.tomato_live.backend.models.Order;
import com.tomato_live.backend.models.OrderStatus;
import com.tomato_live.backend.models.PaymentEvent;
import com.tomato_live.backend.models.PaymentStatus;
import com.tomato_live.backend.repositories.OrderRepository;
import com.tomato_live.backend.repositories.PaymentEventRepository;
import com.tomato_live.backend.services.PaymentService.DuplicateEventException;
import com.tomato_live.backend.services.PaymentService.PaymentConflictException;
import com.tomato_live.backend.services.WebhookSignatureService.InvalidSignatureException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

    private static final String TEST_SECRET = "test-webhook-secret-for-isolated-unit-tests-only";

    @Mock
    private PaymentEventRepository paymentEventRepository;

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private PlatformTransactionManager transactionManager;

    private PaymentService paymentService;

    @BeforeEach
    void setUp() {
        lenient().when(transactionManager.getTransaction(any())).thenAnswer(inv -> new SimpleTransactionStatus());
        WebhookSignatureService signatureService = new WebhookSignatureService(TEST_SECRET, 300);
        paymentService = new PaymentService(
                signatureService,
                paymentEventRepository,
                orderRepository,
                new ObjectMapper(),
                transactionManager
        );
    }

    private String sign(byte[] body, long timestampSeconds) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(TEST_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        mac.update((timestampSeconds + ".").getBytes(StandardCharsets.UTF_8));
        String hex = HexFormat.of().formatHex(mac.doFinal(body));
        return "t=" + timestampSeconds + ",v1=" + hex;
    }

    private Order sampleOrder(UUID orderId, String total) {
        return Order.builder()
                .id(orderId)
                .total(new BigDecimal(total))
                .status(OrderStatus.PLACED)
                .paymentStatus(PaymentStatus.PENDING)
                .build();
    }

    @Test
    void validSignedNestedWebhookMarksPaidAndKeepsOrderPlaced() throws Exception {
        UUID orderId = UUID.randomUUID();
        Order order = sampleOrder(orderId, "450.00");
        byte[] body = """
                {"id":"evt_123","type":"payment.succeeded","data":{"order_id":"%s","amount":450.00}}
                """.formatted(orderId).trim().getBytes(StandardCharsets.UTF_8);

        when(paymentEventRepository.existsByExternalEventId("evt_123")).thenReturn(false);
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(paymentEventRepository.save(any(PaymentEvent.class))).thenAnswer(inv -> inv.getArgument(0));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        String header = sign(body, Instant.now().getEpochSecond());
        Map<String, Object> result = paymentService.processWebhook(body, header);

        assertEquals("processed", result.get("status"));
        assertEquals("evt_123", result.get("eventId"));
        assertEquals("PLACED", result.get("orderStatus"));
        assertEquals("PAID", result.get("paymentStatus"));
        assertEquals(OrderStatus.PLACED, order.getStatus());
        assertEquals(PaymentStatus.PAID, order.getPaymentStatus());

        ArgumentCaptor<PaymentEvent> captor = ArgumentCaptor.forClass(PaymentEvent.class);
        verify(paymentEventRepository).save(captor.capture());
        assertEquals("evt_123", captor.getValue().getExternalEventId());
        assertEquals(0, new BigDecimal("450.00").compareTo(captor.getValue().getAmount()));
    }

    @Test
    void invalidSignatureIsRejected() {
        byte[] body = "{\"id\":\"evt_1\",\"type\":\"payment.succeeded\"}".getBytes(StandardCharsets.UTF_8);
        String badHeader = "t=" + Instant.now().getEpochSecond() + ",v1=deadbeef";
        assertThrows(InvalidSignatureException.class, () -> paymentService.processWebhook(body, badHeader));
        verifyNoInteractions(paymentEventRepository, orderRepository);
    }

    @Test
    void expiredTimestampIsRejected() throws Exception {
        byte[] body = "{\"id\":\"evt_1\",\"type\":\"payment.succeeded\"}".getBytes(StandardCharsets.UTF_8);
        long expired = Instant.now().getEpochSecond() - 600;
        String header = sign(body, expired);
        assertThrows(InvalidSignatureException.class, () -> paymentService.processWebhook(body, header));
        verifyNoInteractions(paymentEventRepository, orderRepository);
    }

    @Test
    void missingDataObjectIsRejected() throws Exception {
        byte[] body = "{\"id\":\"evt_no_data\",\"type\":\"payment.succeeded\"}".getBytes(StandardCharsets.UTF_8);
        String header = sign(body, Instant.now().getEpochSecond());
        assertThrows(IllegalArgumentException.class, () -> paymentService.processWebhook(body, header));
    }

    @Test
    void incorrectAmountIsRejected() throws Exception {
        UUID orderId = UUID.randomUUID();
        Order order = sampleOrder(orderId, "450.00");
        byte[] body = """
                {"id":"evt_wrong_amt","type":"payment.succeeded","data":{"order_id":"%s","amount":449.99}}
                """.formatted(orderId).trim().getBytes(StandardCharsets.UTF_8);

        when(paymentEventRepository.existsByExternalEventId("evt_wrong_amt")).thenReturn(false);
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));

        String header = sign(body, Instant.now().getEpochSecond());
        assertThrows(IllegalArgumentException.class, () -> paymentService.processWebhook(body, header));
        verify(paymentEventRepository, never()).save(any());
        assertEquals(PaymentStatus.PENDING, order.getPaymentStatus());
    }

    @Test
    void duplicatePaymentEventIsRejected() throws Exception {
        UUID orderId = UUID.randomUUID();
        byte[] body = """
                {"id":"evt_dup","type":"payment.succeeded","data":{"order_id":"%s","amount":450.00}}
                """.formatted(orderId).trim().getBytes(StandardCharsets.UTF_8);

        when(paymentEventRepository.existsByExternalEventId("evt_dup")).thenReturn(true);

        String header = sign(body, Instant.now().getEpochSecond());
        assertThrows(DuplicateEventException.class, () -> paymentService.processWebhook(body, header));
        verify(orderRepository, never()).save(any());
    }

    @Test
    void concurrentDuplicateConstraintViolationRecoversToDuplicateEventException() throws Exception {
        UUID orderId = UUID.randomUUID();
        Order order = sampleOrder(orderId, "450.00");
        byte[] body = """
                {"id":"evt_race","type":"payment.succeeded","data":{"order_id":"%s","amount":450.00}}
                """.formatted(orderId).trim().getBytes(StandardCharsets.UTF_8);

        when(paymentEventRepository.existsByExternalEventId("evt_race"))
                .thenReturn(false, false, true);
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(paymentEventRepository.save(any(PaymentEvent.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate key"));

        String header = sign(body, Instant.now().getEpochSecond());
        assertThrows(DuplicateEventException.class, () -> paymentService.processWebhook(body, header));
    }

    @Test
    void paymentSuccessForCancelledOrderIsRejectedWithConflict() throws Exception {
        UUID orderId = UUID.randomUUID();
        Order cancelledOrder = Order.builder()
                .id(orderId)
                .total(new BigDecimal("450.00"))
                .status(OrderStatus.CANCELLED)
                .paymentStatus(PaymentStatus.PENDING)
                .build();
        byte[] body = """
                {"id":"evt_cancelled","type":"payment.succeeded","data":{"order_id":"%s","amount":450.00}}
                """.formatted(orderId).trim().getBytes(StandardCharsets.UTF_8);

        when(paymentEventRepository.existsByExternalEventId("evt_cancelled")).thenReturn(false);
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(cancelledOrder));

        String header = sign(body, Instant.now().getEpochSecond());
        assertThrows(PaymentConflictException.class, () -> paymentService.processWebhook(body, header));
        verify(paymentEventRepository, never()).save(any());
        verify(orderRepository, never()).save(any());
        assertEquals(PaymentStatus.PENDING, cancelledOrder.getPaymentStatus());
    }
}
