package com.tomato_live.backend.config;

import com.tomato_live.backend.controllers.EvaluationController;
import com.tomato_live.backend.controllers.OrderController;
import com.tomato_live.backend.controllers.PaymentController;
import com.tomato_live.backend.controllers.RiderController;
import com.tomato_live.backend.controllers.SupportController;
import com.tomato_live.backend.controllers.TrackingController;
import com.tomato_live.backend.dto.OrderSupportContext;
import com.tomato_live.backend.dto.SupportIntent;
import com.tomato_live.backend.models.DelayReason;
import com.tomato_live.backend.models.DispatchStatus;
import com.tomato_live.backend.models.OrderStatus;
import com.tomato_live.backend.models.PaymentStatus;
import com.tomato_live.backend.services.DelayClassificationService;
import com.tomato_live.backend.services.SupportFallbackService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class OpenApiConfigTest {

    @Test
    void openApiRegistersBearerJwtSecurityScheme() {
        OpenAPI api = new OpenApiConfig().tomatoLiveOpenAPI();
        assertEquals("Tomato Live API", api.getInfo().getTitle());
        assertNotNull(api.getComponents());

        SecurityScheme scheme = api.getComponents().getSecuritySchemes().get(OpenApiConfig.BEARER_AUTH_SCHEME);
        assertNotNull(scheme);
        assertEquals(SecurityScheme.Type.HTTP, scheme.getType());
        assertEquals("bearer", scheme.getScheme());
        assertEquals("JWT", scheme.getBearerFormat());
    }

    @Test
    void allMandatoryControllersCarryOpenApiAnnotationsAndPublicWebhookOverridesSecurity() throws Exception {
        assertTrue(OrderController.class.getMethod("createOrder",
                com.tomato_live.backend.models.User.class, String.class,
                com.tomato_live.backend.dto.CreateOrderRequest.class).isAnnotationPresent(Operation.class));
        assertTrue(OrderController.class.getMethod("getOrderById",
                com.tomato_live.backend.models.User.class, UUID.class).isAnnotationPresent(Operation.class));
        assertTrue(OrderController.class.getMethod("updateOrderStatus",
                com.tomato_live.backend.models.User.class, UUID.class,
                com.tomato_live.backend.dto.UpdateOrderStatusRequest.class).isAnnotationPresent(Operation.class));

        Method webhook = PaymentController.class.getMethod("handleWebhook", byte[].class, String.class);
        assertTrue(webhook.isAnnotationPresent(Operation.class));
        assertTrue(webhook.isAnnotationPresent(SecurityRequirements.class));

        Method eval = EvaluationController.class.getMethod("createActors",
                com.tomato_live.backend.dto.EvaluationRequest.class);
        assertTrue(eval.isAnnotationPresent(Operation.class));
        assertTrue(eval.isAnnotationPresent(SecurityRequirements.class));

        assertTrue(RiderController.class.getMethod("updateLocation",
                com.tomato_live.backend.models.User.class, UUID.class,
                com.tomato_live.backend.dto.RiderLocationRequest.class).isAnnotationPresent(Operation.class));
        assertTrue(RiderController.class.getMethod("getOffers",
                com.tomato_live.backend.models.User.class, UUID.class).isAnnotationPresent(Operation.class));
        assertTrue(RiderController.class.getMethod("acceptOffer",
                com.tomato_live.backend.models.User.class, UUID.class, UUID.class).isAnnotationPresent(Operation.class));
        assertTrue(TrackingController.class.getMethod("trackOrder",
                com.tomato_live.backend.models.User.class, UUID.class).isAnnotationPresent(Operation.class));
        assertTrue(SupportController.class.getMethod("ask",
                com.tomato_live.backend.models.User.class,
                com.tomato_live.backend.dto.SupportRequest.class).isAnnotationPresent(Operation.class));

        // Public auth endpoints must override global bearerAuth security
        Method register = com.tomato_live.backend.controllers.UserController.class.getMethod(
                "register", com.tomato_live.backend.dto.RegisterRequest.class);
        Method login = com.tomato_live.backend.controllers.UserController.class.getMethod(
                "login", com.tomato_live.backend.dto.LoginRequest.class);
        assertTrue(register.isAnnotationPresent(SecurityRequirements.class));
        assertTrue(login.isAnnotationPresent(SecurityRequirements.class));

        // Payment webhook documents JSON request body schema despite raw byte[] signature param
        Operation webhookOp = webhook.getAnnotation(Operation.class);
        assertNotNull(webhookOp.requestBody());
        assertEquals(1, webhookOp.requestBody().content().length);
        assertEquals("application/json", webhookOp.requestBody().content()[0].mediaType());
    }

    @Test
    void assignedRiderWordingUsesFactualPickupPendingMessage() {
        String expected = "A rider has been assigned to your order. Pickup is pending.";
        DelayClassificationService delayService = new DelayClassificationService(3, 45);
        assertEquals(expected, delayService.explainForCustomer(DelayReason.AWAITING_PICKUP));

        Instant now = Instant.now();
        OrderSupportContext ctx = new OrderSupportContext(
                UUID.randomUUID(), OrderStatus.READY, PaymentStatus.PAID, DispatchStatus.ASSIGNED,
                "Spice Route", new BigDecimal("450.00"), now, now, now, null, null,
                true, true, true, 0, false, null, null, DelayReason.AWAITING_PICKUP, now
        );
        SupportFallbackService fallback = new SupportFallbackService();
        assertEquals(expected, fallback.buildAnswerForIntent(ctx, SupportIntent.RIDER_ASSIGNMENT));
        assertEquals(expected, fallback.buildAnswerForIntent(ctx, SupportIntent.DELAY_REASON));
        assertEquals(expected, fallback.buildAnswerForIntent(ctx, SupportIntent.ORDER_STATUS));
    }
}
