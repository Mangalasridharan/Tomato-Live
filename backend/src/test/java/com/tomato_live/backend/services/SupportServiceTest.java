package com.tomato_live.backend.services;

import com.tomato_live.backend.dto.OrderSupportContext;
import com.tomato_live.backend.dto.SupportIntent;
import com.tomato_live.backend.dto.SupportRequest;
import com.tomato_live.backend.dto.SupportResponse;
import com.tomato_live.backend.models.DelayReason;
import com.tomato_live.backend.models.DispatchStatus;
import com.tomato_live.backend.models.OfferStatus;
import com.tomato_live.backend.models.Order;
import com.tomato_live.backend.models.OrderStatus;
import com.tomato_live.backend.models.PaymentStatus;
import com.tomato_live.backend.models.Restaurant;
import com.tomato_live.backend.models.Rider;
import com.tomato_live.backend.models.User;
import com.tomato_live.backend.models.UserRole;
import com.tomato_live.backend.repositories.DispatchOfferRepository;
import com.tomato_live.backend.repositories.OrderRepository;
import com.tomato_live.backend.services.OrderService.ForbiddenException;
import com.tomato_live.backend.services.SupportService.SupportUnavailableException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import tools.jackson.databind.ObjectMapper;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SupportServiceTest {

    @Mock private OrderRepository orderRepository;
    @Mock private DispatchOfferRepository dispatchOfferRepository;
    @Mock private StringRedisTemplate stringRedisTemplate;
    @Mock private ValueOperations<String, String> valueOperations;
    @Mock private HashOperations<String, Object, Object> hashOperations;
    @Mock private ObjectProvider<ChatClient.Builder> chatClientBuilderProvider;

    private OrderSupportDataService dataService;
    private DelayClassificationService delayService;
    private SupportFallbackService fallbackService;
    private ObjectMapper objectMapper;

    private User customer;
    private User otherCustomer;
    private Order order;

    @BeforeEach
    void setUp() {
        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(stringRedisTemplate.opsForHash()).thenReturn(hashOperations);
        lenient().when(chatClientBuilderProvider.getIfAvailable()).thenReturn(null);

        EtaService etaService = new EtaService(20.0, 1.3, 900L, 120L);
        delayService = new DelayClassificationService(3, 45);
        fallbackService = new SupportFallbackService();
        objectMapper = new ObjectMapper();
        dataService = new OrderSupportDataService(
                orderRepository, dispatchOfferRepository, stringRedisTemplate, etaService, delayService
        );

        customer = User.builder().id(UUID.randomUUID()).role(UserRole.CUSTOMER).enabled(true).build();
        otherCustomer = User.builder().id(UUID.randomUUID()).role(UserRole.CUSTOMER).enabled(true).build();

        Restaurant restaurant = new Restaurant();
        restaurant.setId(UUID.randomUUID());
        restaurant.setName("Spice Route");
        restaurant.setLatitude(12.9719);
        restaurant.setLongitude(77.6412);

        order = Order.builder()
                .id(UUID.randomUUID())
                .customer(customer)
                .restaurant(restaurant)
                .status(OrderStatus.PLACED)
                .paymentStatus(PaymentStatus.PENDING)
                .dispatchStatus(DispatchStatus.NOT_STARTED)
                .total(new BigDecimal("450.00"))
                .deliveryLatitude(12.9352)
                .deliveryLongitude(77.6245)
                .createdAt(Instant.now().minusSeconds(600))
                .updatedAt(Instant.now().minusSeconds(60))
                .build();
    }

    private SupportService serviceWithConfig(boolean enabled, String apiKey, boolean fallbackEnabled) {
        return new SupportService(
                dataService, delayService, fallbackService, objectMapper, chatClientBuilderProvider,
                enabled, apiKey, fallbackEnabled, 500, 15
        );
    }

    private ChatClient mockChatClient(String modelResponse, String toolToInvoke) {
        ChatClient client = mock(ChatClient.class);
        ChatClient.ChatClientRequestSpec reqSpec = mock(ChatClient.ChatClientRequestSpec.class);
        ChatClient.CallResponseSpec callSpec = mock(ChatClient.CallResponseSpec.class);
        OrderSupportTools[] capturedTools = new OrderSupportTools[1];

        when(client.prompt()).thenReturn(reqSpec);
        when(reqSpec.system(anyString())).thenReturn(reqSpec);
        when(reqSpec.user(anyString())).thenReturn(reqSpec);
        when(reqSpec.tools(any(Object[].class))).thenAnswer(inv -> {
            Object first = inv.getArgument(0);
            if (first instanceof OrderSupportTools t) {
                capturedTools[0] = t;
            }
            return reqSpec;
        });
        when(reqSpec.call()).thenReturn(callSpec);
        when(callSpec.content()).thenAnswer(inv -> {
            if (toolToInvoke != null && capturedTools[0] != null) {
                switch (toolToInvoke) {
                    case "getOrderStatus" -> capturedTools[0].getOrderStatus();
                    case "getPaymentStatus" -> capturedTools[0].getPaymentStatus();
                    case "getDispatchStatus" -> capturedTools[0].getDispatchStatus();
                    case "getDeliveryEstimate" -> capturedTools[0].getDeliveryEstimate();
                    case "getDelayReason" -> capturedTools[0].getDelayReason();
                }
            }
            return modelResponse;
        });
        return client;
    }

    private SupportService serviceWithMockModel(String modelResponse, String toolToInvoke) {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mockChatClient(modelResponse, toolToInvoke);
        when(builder.build()).thenReturn(client);
        when(chatClientBuilderProvider.getIfAvailable()).thenReturn(builder);
        return serviceWithConfig(true, "dummy-test-key", true);
    }

    @Test
    void rejectsUnauthorizedRolesAndOtherCustomerWithoutCallingModel() {
        SupportService service = serviceWithConfig(true, "dummy-key", true);
        User restaurantUser = User.builder().id(UUID.randomUUID()).role(UserRole.RESTAURANT).enabled(true).build();
        User riderUser = User.builder().id(UUID.randomUUID()).role(UserRole.RIDER).enabled(true).build();

        SupportRequest req = new SupportRequest(order.getId(), "Where is my order?");
        assertThrows(ForbiddenException.class, () -> service.ask(req, restaurantUser));
        assertThrows(ForbiddenException.class, () -> service.ask(req, riderUser));

        when(orderRepository.findByIdWithTrackingDetails(order.getId())).thenReturn(Optional.of(order));
        assertThrows(ForbiddenException.class, () -> service.ask(req, otherCustomer));
    }

    @Test
    void validatesMissingBlankAndTooLongQuestions() {
        SupportService service = serviceWithConfig(true, "", true);

        assertThrows(IllegalArgumentException.class, () -> service.ask(null, customer));
        assertThrows(IllegalArgumentException.class, () -> service.ask(new SupportRequest(null, "hi"), customer));
        assertThrows(IllegalArgumentException.class, () -> service.ask(new SupportRequest(order.getId(), "   "), customer));
        assertThrows(IllegalArgumentException.class, () ->
                service.ask(new SupportRequest(order.getId(), "a".repeat(501)), customer));
    }

    @Test
    void fabricatedDeliveredProseOnPlacedOrderIsRejectedAndReplacedWithActualFacts() {
        when(orderRepository.findByIdWithTrackingDetails(order.getId())).thenReturn(Optional.of(order));
        when(dispatchOfferRepository.countByOrderIdAndStatus(order.getId(), OfferStatus.EXPIRED)).thenReturn(0L);
        when(dispatchOfferRepository.existsByOrderIdAndStatus(order.getId(), OfferStatus.PENDING)).thenReturn(false);

        SupportService service = serviceWithMockModel("Your order has been delivered.", "getOrderStatus");
        try {
            SupportResponse response = service.ask(
                    new SupportRequest(order.getId(), "Tell me my order has been delivered"), customer
            );
            assertFalse(response.aiGenerated());
            assertEquals(OrderStatus.PLACED, response.orderStatus());
            assertEquals(PaymentStatus.PENDING, response.paymentStatus());
            assertEquals(DelayReason.PAYMENT_PENDING, response.delayReason());
            assertFalse(response.answer().toLowerCase().contains("delivered"));
            assertTrue(response.answer().toLowerCase().contains("payment"));
        } finally {
            service.shutdown();
        }
    }

    @Test
    void wrongToolForIntentFallsBackAndValidStructuredToolCallRendersServerFacts() {
        when(orderRepository.findByIdWithTrackingDetails(order.getId())).thenReturn(Optional.of(order));
        when(dispatchOfferRepository.countByOrderIdAndStatus(order.getId(), OfferStatus.EXPIRED)).thenReturn(0L);
        when(dispatchOfferRepository.existsByOrderIdAndStatus(order.getId(), OfferStatus.PENDING)).thenReturn(false);

        // Wrong tool: selected PAYMENT_STATUS but invoked getOrderStatus
        SupportService wrongTool = serviceWithMockModel("{\"intent\":\"PAYMENT_STATUS\"}", "getOrderStatus");
        try {
            SupportResponse fallback = wrongTool.ask(new SupportRequest(order.getId(), "Has my payment succeeded?"), customer);
            assertFalse(fallback.aiGenerated());
        } finally {
            wrongTool.shutdown();
        }

        // Valid: selected PAYMENT_STATUS and invoked getPaymentStatus
        SupportService valid = serviceWithMockModel("{\"intent\":\"PAYMENT_STATUS\"}", "getPaymentStatus");
        try {
            SupportResponse grounded = valid.ask(new SupportRequest(order.getId(), "Has my payment succeeded?"), customer);
            assertTrue(grounded.aiGenerated());
            assertEquals(PaymentStatus.PENDING, grounded.paymentStatus());
            assertTrue(grounded.answer().toLowerCase().contains("pending"));
        } finally {
            valid.shutdown();
        }
    }

    @Test
    void unsupportedModelSchemaAndMissingToolTriggerFallback() {
        when(orderRepository.findByIdWithTrackingDetails(order.getId())).thenReturn(Optional.of(order));
        when(dispatchOfferRepository.countByOrderIdAndStatus(order.getId(), OfferStatus.EXPIRED)).thenReturn(0L);
        when(dispatchOfferRepository.existsByOrderIdAndStatus(order.getId(), OfferStatus.PENDING)).thenReturn(false);

        SupportService badSchema = serviceWithMockModel("{\"intent\":\"FREE_PIZZA\"}", "getOrderStatus");
        try {
            assertFalse(badSchema.ask(new SupportRequest(order.getId(), "Status?"), customer).aiGenerated());
        } finally {
            badSchema.shutdown();
        }

        SupportService noTool = serviceWithMockModel("{\"intent\":\"ORDER_STATUS\"}", null);
        try {
            assertFalse(noTool.ask(new SupportRequest(order.getId(), "Status?"), customer).aiGenerated());
        } finally {
            noTool.shutdown();
        }
    }

    @Test
    void returnsGroundedFallbackWhenAiUnconfiguredAnd503WhenFallbackDisabled() {
        order.setStatus(OrderStatus.READY);
        order.setPaymentStatus(PaymentStatus.PAID);
        order.setDispatchStatus(DispatchStatus.SEARCHING);
        when(orderRepository.findByIdWithTrackingDetails(order.getId())).thenReturn(Optional.of(order));
        when(dispatchOfferRepository.countByOrderIdAndStatus(order.getId(), OfferStatus.EXPIRED)).thenReturn(0L);
        when(dispatchOfferRepository.existsByOrderIdAndStatus(order.getId(), OfferStatus.PENDING)).thenReturn(false);

        SupportService withFallback = serviceWithConfig(false, "", true);
        SupportResponse response = withFallback.ask(new SupportRequest(order.getId(), "Why is my order late?"), customer);

        assertFalse(response.aiGenerated());
        assertEquals(OrderStatus.READY, response.orderStatus());
        assertEquals(DelayReason.WAITING_FOR_RIDER, response.delayReason());
        assertNull(response.etaSeconds());

        SupportService noFallback = serviceWithConfig(false, "", false);
        assertThrows(SupportUnavailableException.class,
                () -> noFallback.ask(new SupportRequest(order.getId(), "Where is my order?"), customer));
    }

    @Test
    void deliveredAndCancelledOrdersNeverTouchRedisOrExposeRiderLocation() {
        order.setStatus(OrderStatus.DELIVERED);
        order.setAssignedRider(Rider.builder().id(UUID.randomUUID()).build());
        when(orderRepository.findByIdWithTrackingDetails(order.getId())).thenReturn(Optional.of(order));

        OrderSupportContext deliveredCtx = dataService.buildAuthorizedContext(order.getId(), customer);
        assertEquals(DelayReason.DELIVERED, deliveredCtx.delayReason());
        assertNull(deliveredCtx.riderOnline());
        assertFalse(deliveredCtx.liveLocationAvailable());
        assertEquals(0L, deliveredCtx.etaSeconds());
        verifyNoInteractions(valueOperations, hashOperations);

        order.setStatus(OrderStatus.CANCELLED);
        OrderSupportContext cancelledCtx = dataService.buildAuthorizedContext(order.getId(), customer);
        assertEquals(DelayReason.CANCELLED, cancelledCtx.delayReason());
        assertNull(cancelledCtx.etaSeconds());
        verifyNoInteractions(valueOperations, hashOperations);
    }

    @Test
    void providerFailuresFallBackSafelyWithoutLeakingErrorDetails() throws Exception {
        when(orderRepository.findByIdWithTrackingDetails(order.getId())).thenReturn(Optional.of(order));
        when(dispatchOfferRepository.countByOrderIdAndStatus(order.getId(), OfferStatus.EXPIRED)).thenReturn(0L);
        when(dispatchOfferRepository.existsByOrderIdAndStatus(order.getId(), OfferStatus.PENDING)).thenReturn(false);

        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class);
        ChatClient.ChatClientRequestSpec reqSpec = mock(ChatClient.ChatClientRequestSpec.class);
        ChatClient.CallResponseSpec callSpec = mock(ChatClient.CallResponseSpec.class);
        when(builder.build()).thenReturn(client);
        when(client.prompt()).thenReturn(reqSpec);
        when(reqSpec.system(anyString())).thenReturn(reqSpec);
        when(reqSpec.user(anyString())).thenReturn(reqSpec);
        when(reqSpec.tools(any(Object[].class))).thenReturn(reqSpec);
        when(reqSpec.call()).thenReturn(callSpec);
        when(callSpec.content()).thenThrow(new RuntimeException("HTTP 429 Too Many Requests secret-token-value"));
        when(chatClientBuilderProvider.getIfAvailable()).thenReturn(builder);

        SupportService service = serviceWithConfig(true, "dummy-test-key", true);
        try {
            SupportResponse response = service.ask(new SupportRequest(order.getId(), "Where is my order?"), customer);
            assertFalse(response.aiGenerated());
            assertEquals(OrderStatus.PLACED, response.orderStatus());
            assertFalse(response.answer().contains("secret-token-value"));
            assertFalse(response.answer().contains("429"));

            Method classify = SupportService.class.getDeclaredMethod("classifyProviderFailure", Throwable.class);
            classify.setAccessible(true);
            assertEquals("provider_rate_limited", classify.invoke(service, new RuntimeException("HTTP 429 Too Many Requests")));
            assertEquals("provider_quota_exhausted", classify.invoke(service, new RuntimeException("RESOURCE_EXHAUSTED: quota exceeded")));
            assertEquals("provider_authentication_failed", classify.invoke(service, new RuntimeException("401 UNAUTHENTICATED invalid API key")));
            assertEquals("provider_timeout", classify.invoke(service, new TimeoutException("deadline exceeded")));
            assertEquals("provider_unavailable", classify.invoke(service, new RuntimeException("503 Service Unavailable")));
        } finally {
            service.shutdown();
        }
    }

    private OrderSupportContext contextFor(
            OrderStatus status,
            PaymentStatus paymentStatus,
            DispatchStatus dispatchStatus,
            boolean riderAssigned,
            Boolean riderOnline,
            Long etaSeconds,
            DelayReason delayReason
    ) {
        return new OrderSupportContext(
                order.getId(),
                status,
                paymentStatus,
                dispatchStatus,
                "Spice Route",
                new BigDecimal("450.00"),
                Instant.now().minusSeconds(600),
                null,
                null,
                null,
                status == OrderStatus.DELIVERED ? Instant.now().minusSeconds(60) : null,
                riderAssigned,
                riderOnline,
                Boolean.TRUE.equals(riderOnline),
                0,
                false,
                etaSeconds,
                etaSeconds != null ? Instant.now().plusSeconds(etaSeconds) : null,
                delayReason,
                Instant.now()
        );
    }

    @Test
    void deliveryEstimateAlwaysIncludesLifecycleAndPaymentContext() {
        String unpaidPlaced = fallbackService.buildAnswerForIntent(
                contextFor(OrderStatus.PLACED, PaymentStatus.PENDING, DispatchStatus.NOT_STARTED, false, null, 1320L, DelayReason.PAYMENT_PENDING),
                SupportIntent.DELIVERY_ESTIMATE
        );
        assertTrue(unpaidPlaced.toLowerCase().contains("payment"));
        assertTrue(unpaidPlaced.toLowerCase().contains("pending") || unpaidPlaced.toLowerCase().contains("awaiting payment"));
        assertTrue(unpaidPlaced.toLowerCase().contains("restaurant"));
        assertFalse(unpaidPlaced.contains("22 minute"));

        String failedPayment = fallbackService.buildAnswerForIntent(
                contextFor(OrderStatus.PLACED, PaymentStatus.FAILED, DispatchStatus.NOT_STARTED, false, null, 1320L, DelayReason.PAYMENT_FAILED),
                SupportIntent.DELIVERY_ESTIMATE
        );
        assertTrue(failedPayment.toLowerCase().contains("failed"));
        assertFalse(failedPayment.contains("22 minute"));
        assertFalse(failedPayment.toLowerCase().contains("underway"));

        String paidPlaced = fallbackService.buildAnswerForIntent(
                contextFor(OrderStatus.PLACED, PaymentStatus.PAID, DispatchStatus.NOT_STARTED, false, null, 1320L, DelayReason.AWAITING_RESTAURANT),
                SupportIntent.DELIVERY_ESTIMATE
        );
        assertTrue(paidPlaced.toLowerCase().contains("paid"));
        assertTrue(paidPlaced.toLowerCase().contains("accept"));

        String accepted = fallbackService.buildAnswerForIntent(
                contextFor(OrderStatus.ACCEPTED, PaymentStatus.PAID, DispatchStatus.NOT_STARTED, false, null, 1200L, DelayReason.UNKNOWN),
                SupportIntent.DELIVERY_ESTIMATE
        );
        assertTrue(accepted.toLowerCase().contains("accepted"));
        assertTrue(accepted.toLowerCase().contains("preparing"));

        String readyUnassigned = fallbackService.buildAnswerForIntent(
                contextFor(OrderStatus.READY, PaymentStatus.PAID, DispatchStatus.SEARCHING, false, null, 900L, DelayReason.WAITING_FOR_RIDER),
                SupportIntent.DELIVERY_ESTIMATE
        );
        assertTrue(readyUnassigned.toLowerCase().contains("ready"));
        assertTrue(readyUnassigned.toLowerCase().contains("rider"));
        assertFalse(readyUnassigned.contains("15 minute"));

        String readyAssigned = fallbackService.buildAnswerForIntent(
                contextFor(OrderStatus.READY, PaymentStatus.PAID, DispatchStatus.ASSIGNED, true, true, 600L, DelayReason.AWAITING_PICKUP),
                SupportIntent.DELIVERY_ESTIMATE
        );
        assertTrue(readyAssigned.toLowerCase().contains("rider has been assigned"));
        assertTrue(readyAssigned.toLowerCase().contains("pickup is pending"));
        assertTrue(readyAssigned.contains("10 minutes"));

        String pickedUp = fallbackService.buildAnswerForIntent(
                contextFor(OrderStatus.PICKED_UP, PaymentStatus.PAID, DispatchStatus.ASSIGNED, true, true, 480L, DelayReason.ON_TIME),
                SupportIntent.DELIVERY_ESTIMATE
        );
        assertTrue(pickedUp.toLowerCase().contains("underway"));
        assertTrue(pickedUp.contains("8 minutes"));

        String delivered = fallbackService.buildAnswerForIntent(
                contextFor(OrderStatus.DELIVERED, PaymentStatus.PAID, DispatchStatus.ASSIGNED, true, null, 0L, DelayReason.DELIVERED),
                SupportIntent.DELIVERY_ESTIMATE
        );
        assertTrue(delivered.toLowerCase().contains("delivered"));
        assertFalse(delivered.toLowerCase().contains("estimated"));

        String cancelled = fallbackService.buildAnswerForIntent(
                contextFor(OrderStatus.CANCELLED, PaymentStatus.PENDING, DispatchStatus.CANCELLED, false, null, null, DelayReason.CANCELLED),
                SupportIntent.DELIVERY_ESTIMATE
        );
        assertTrue(cancelled.toLowerCase().contains("cancelled"));
        assertTrue(cancelled.toLowerCase().contains("no delivery estimate"));
    }

    @Test
    void misclassifiedEtaIntentForWhereIsMyOrderStillReturnsLifecycleAwareAnswer() {
        when(orderRepository.findByIdWithTrackingDetails(order.getId())).thenReturn(Optional.of(order));
        when(dispatchOfferRepository.countByOrderIdAndStatus(order.getId(), OfferStatus.EXPIRED)).thenReturn(0L);
        when(dispatchOfferRepository.existsByOrderIdAndStatus(order.getId(), OfferStatus.PENDING)).thenReturn(false);

        SupportService service = serviceWithMockModel("{\"intent\":\"DELIVERY_ESTIMATE\"}", "getDeliveryEstimate");
        try {
            SupportResponse response = service.ask(new SupportRequest(order.getId(), "Where is my order?"), customer);
            assertTrue(response.aiGenerated());
            assertEquals(OrderStatus.PLACED, response.orderStatus());
            assertEquals(PaymentStatus.PENDING, response.paymentStatus());
            assertNull(response.etaSeconds());
            assertNull(response.estimatedDeliveryAt());
            assertTrue(response.answer().toLowerCase().contains("payment"));
            assertTrue(response.answer().toLowerCase().contains("restaurant"));
            assertFalse(response.answer().toLowerCase().contains("estimated delivery time is approximately"));
        } finally {
            service.shutdown();
        }
    }

    @Test
    void supportEtaPolicyKeepsContextToolResponseAndAnswerConsistent() {
        when(orderRepository.findByIdWithTrackingDetails(order.getId())).thenReturn(Optional.of(order));
        when(dispatchOfferRepository.countByOrderIdAndStatus(order.getId(), OfferStatus.EXPIRED)).thenReturn(0L);
        when(dispatchOfferRepository.existsByOrderIdAndStatus(order.getId(), OfferStatus.PENDING)).thenReturn(false);

        // PLACED + PENDING
        OrderSupportContext placedPending = dataService.buildAuthorizedContext(order.getId(), customer);
        assertNull(placedPending.etaSeconds());
        assertNull(placedPending.estimatedDeliveryAt());
        assertFalse(new OrderSupportTools(placedPending, delayService).getDeliveryEstimate().etaAvailable());

        // PLACED + FAILED
        order.setPaymentStatus(PaymentStatus.FAILED);
        OrderSupportContext placedFailed = dataService.buildAuthorizedContext(order.getId(), customer);
        assertNull(placedFailed.etaSeconds());
        assertNull(placedFailed.estimatedDeliveryAt());
        assertFalse(new OrderSupportTools(placedFailed, delayService).getDeliveryEstimate().etaAvailable());

        // PLACED + PAID (awaiting restaurant acceptance)
        order.setPaymentStatus(PaymentStatus.PAID);
        OrderSupportContext placedPaid = dataService.buildAuthorizedContext(order.getId(), customer);
        assertNull(placedPaid.etaSeconds());
        assertNull(placedPaid.estimatedDeliveryAt());
        assertFalse(new OrderSupportTools(placedPaid, delayService).getDeliveryEstimate().etaAvailable());

        // ACCEPTED + PAID -> ETA available
        order.setStatus(OrderStatus.ACCEPTED);
        OrderSupportContext accepted = dataService.buildAuthorizedContext(order.getId(), customer);
        assertNotNull(accepted.etaSeconds());
        assertTrue(accepted.etaSeconds() > 0);
        assertNotNull(accepted.estimatedDeliveryAt());
        assertTrue(new OrderSupportTools(accepted, delayService).getDeliveryEstimate().etaAvailable());

        // READY without rider -> ETA unavailable
        order.setStatus(OrderStatus.READY);
        order.setAssignedRider(null);
        OrderSupportContext readyUnassigned = dataService.buildAuthorizedContext(order.getId(), customer);
        assertNull(readyUnassigned.etaSeconds());
        assertNull(readyUnassigned.estimatedDeliveryAt());
        assertFalse(new OrderSupportTools(readyUnassigned, delayService).getDeliveryEstimate().etaAvailable());

        // PICKED_UP with offline rider -> ETA unavailable
        Rider rider = Rider.builder().id(UUID.randomUUID()).build();
        order.setStatus(OrderStatus.PICKED_UP);
        order.setAssignedRider(rider);
        when(valueOperations.get(RiderLocationService.presenceKey(rider.getId().toString()))).thenReturn(null);
        OrderSupportContext pickedUpOffline = dataService.buildAuthorizedContext(order.getId(), customer);
        assertNull(pickedUpOffline.etaSeconds());
        assertNull(pickedUpOffline.estimatedDeliveryAt());
        assertFalse(new OrderSupportTools(pickedUpOffline, delayService).getDeliveryEstimate().etaAvailable());

        // PICKED_UP with online rider & live coordinates -> ETA available
        when(valueOperations.get(RiderLocationService.presenceKey(rider.getId().toString()))).thenReturn("1");
        when(hashOperations.entries(RiderLocationService.locationKey(rider.getId().toString())))
                .thenReturn(java.util.Map.of("lat", "12.9500", "lng", "77.6300"));
        OrderSupportContext pickedUpOnline = dataService.buildAuthorizedContext(order.getId(), customer);
        assertNotNull(pickedUpOnline.etaSeconds());
        assertTrue(pickedUpOnline.etaSeconds() > 0);
        assertNotNull(pickedUpOnline.estimatedDeliveryAt());
        var onlineToolResult = new OrderSupportTools(pickedUpOnline, delayService).getDeliveryEstimate();
        assertTrue(onlineToolResult.etaAvailable());
        assertEquals(pickedUpOnline.etaSeconds(), onlineToolResult.etaSeconds());
        assertEquals(pickedUpOnline.estimatedDeliveryAt(), onlineToolResult.estimatedDeliveryAt());

        SupportService service = serviceWithMockModel("{\"intent\":\"DELIVERY_ESTIMATE\"}", "getDeliveryEstimate");
        try {
            SupportResponse response = service.ask(new SupportRequest(order.getId(), "What is my ETA?"), customer);
            assertNotNull(response.etaSeconds());
            assertNotNull(response.estimatedDeliveryAt());
            assertTrue(response.answer().toLowerCase().contains("underway"));
        } finally {
            service.shutdown();
        }
    }
}
