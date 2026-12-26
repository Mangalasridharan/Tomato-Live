package com.tomato_live.backend.services;

import com.tomato_live.backend.dto.PaymentWebhookRequest;
import com.tomato_live.backend.models.Order;
import com.tomato_live.backend.models.OrderStatus;
import com.tomato_live.backend.models.PaymentEvent;
import com.tomato_live.backend.models.PaymentStatus;
import com.tomato_live.backend.repositories.OrderRepository;
import com.tomato_live.backend.repositories.PaymentEventRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
public class PaymentService {

    private static final int MAX_EVENT_ID_LENGTH = 255;
    private static final int MAX_EVENT_TYPE_LENGTH = 100;

    private final WebhookSignatureService signatureService;
    private final PaymentEventRepository paymentEventRepository;
    private final OrderRepository orderRepository;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate writeTx;
    private final TransactionTemplate readTx;

    public PaymentService(
            WebhookSignatureService signatureService,
            PaymentEventRepository paymentEventRepository,
            OrderRepository orderRepository,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager
    ) {
        this.signatureService = signatureService;
        this.paymentEventRepository = paymentEventRepository;
        this.orderRepository = orderRepository;
        this.objectMapper = objectMapper;

        this.writeTx = new TransactionTemplate(transactionManager);
        this.writeTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        this.readTx = new TransactionTemplate(transactionManager);
        this.readTx.setReadOnly(true);
        this.readTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public Map<String, Object> processWebhook(byte[] rawBody, String signatureHeader) {
        // 1. Verify timestamp + HMAC-SHA256 signature BEFORE parsing JSON
        signatureService.verify(rawBody, signatureHeader);

        // 2. Deserialize JSON payload
        PaymentWebhookRequest request = parsePayload(rawBody);
        validatePayload(request);

        String eventId = request.id().trim();
        String eventType = request.type().trim();
        UUID orderId = request.data().orderId();
        BigDecimal amount = request.data().amount();
        PaymentStatus targetStatus = resolveTargetPaymentStatus(eventType);

        // 3. Early duplicate check
        Boolean alreadyExists = readTx.execute(status -> paymentEventRepository.existsByExternalEventId(eventId));
        if (Boolean.TRUE.equals(alreadyExists)) {
            throw new DuplicateEventException("Duplicate payment event: " + eventId);
        }

        // 4. Atomically lock order, verify amount, insert PaymentEvent, update paymentStatus
        try {
            return writeTx.execute(status -> {
                if (paymentEventRepository.existsByExternalEventId(eventId)) {
                    throw new DuplicateEventException("Duplicate payment event: " + eventId);
                }

                Order order = orderRepository.findByIdForUpdate(orderId)
                        .orElseThrow(() -> new ResourceNotFoundException("Order not found"));

                if (order.getTotal().compareTo(amount) != 0) {
                    throw new IllegalArgumentException("Payment amount does not match order total");
                }

                if (order.getPaymentStatus() == PaymentStatus.PAID) {
                    throw new PaymentConflictException("Order is already paid");
                }

                if (targetStatus == PaymentStatus.PAID && order.getStatus() == OrderStatus.CANCELLED) {
                    throw new PaymentConflictException("Cannot mark a cancelled order as PAID");
                }

                paymentEventRepository.save(PaymentEvent.builder()
                        .externalEventId(eventId)
                        .order(order)
                        .eventType(eventType)
                        .amount(amount)
                        .build());

                // Only paymentStatus changes; order status remains PLACED for restaurant acceptance
                order.setPaymentStatus(targetStatus);
                orderRepository.save(order);

                return Map.of(
                        "status", "processed",
                        "eventId", eventId,
                        "orderId", order.getId(),
                        "orderStatus", order.getStatus().name(),
                        "paymentStatus", order.getPaymentStatus().name()
                );
            });
        } catch (DataIntegrityViolationException ex) {
            // Concurrent duplicate recovery outside failed transaction
            Boolean existsAfterConflict = readTx.execute(
                    status -> paymentEventRepository.existsByExternalEventId(eventId)
            );
            if (Boolean.TRUE.equals(existsAfterConflict)) {
                throw new DuplicateEventException("Duplicate payment event: " + eventId);
            }
            throw ex;
        }
    }

    private PaymentWebhookRequest parsePayload(byte[] rawBody) {
        try {
            return objectMapper.readValue(rawBody, PaymentWebhookRequest.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid JSON payment webhook payload");
        }
    }

    private void validatePayload(PaymentWebhookRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Webhook payload is required");
        }
        if (request.id() == null || request.id().isBlank()) {
            throw new IllegalArgumentException("Event id is required");
        }
        if (request.id().trim().length() > MAX_EVENT_ID_LENGTH) {
            throw new IllegalArgumentException("Event id must be at most " + MAX_EVENT_ID_LENGTH + " characters");
        }
        if (request.type() == null || request.type().isBlank()) {
            throw new IllegalArgumentException("Event type is required");
        }
        if (request.type().trim().length() > MAX_EVENT_TYPE_LENGTH) {
            throw new IllegalArgumentException("Event type must be at most " + MAX_EVENT_TYPE_LENGTH + " characters");
        }
        if (request.data() == null) {
            throw new IllegalArgumentException("data object is required");
        }
        if (request.data().orderId() == null) {
            throw new IllegalArgumentException("data.order_id is required");
        }
        if (request.data().amount() == null || request.data().amount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("data.amount must be greater than zero");
        }
    }

    private PaymentStatus resolveTargetPaymentStatus(String eventType) {
        String normalized = eventType.toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "PAYMENT.SUCCEEDED", "PAYMENT_SUCCEEDED", "PAID" -> PaymentStatus.PAID;
            case "PAYMENT.FAILED", "PAYMENT_FAILED", "FAILED" -> PaymentStatus.FAILED;
            default -> throw new IllegalArgumentException("Unsupported payment event type: " + eventType);
        };
    }

    public static class DuplicateEventException extends RuntimeException {
        public DuplicateEventException(String message) {
            super(message);
        }
    }

    public static class PaymentConflictException extends RuntimeException {
        public PaymentConflictException(String message) {
            super(message);
        }
    }

    public static class ResourceNotFoundException extends RuntimeException {
        public ResourceNotFoundException(String message) {
            super(message);
        }
    }
}
