package com.tomato_live.backend.services;

import com.tomato_live.backend.dto.OrderSupportContext;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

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
}
