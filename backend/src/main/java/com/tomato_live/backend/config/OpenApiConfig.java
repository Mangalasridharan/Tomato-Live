package com.tomato_live.backend.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    public static final String BEARER_AUTH_SCHEME = "bearerAuth";

    @Bean
    public OpenAPI tomatoLiveOpenAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("Tomato Live API")
                        .version("1.0.0")
                        .description("""
                                Hyperlocal food delivery backend for AccioJob India AI Open Round 2.

                                ## Authentication
                                Use `Authorization: Bearer <jwt>` obtained from `/api/users/login` or `/api/eval/actors`.
                                - **Customer ID**: `User.id`
                                - **Restaurant ID**: `Restaurant.id` (unique 1:1 profile linked to `User.id`)
                                - **Rider ID**: `Rider.id` (unique 1:1 profile linked to `User.id`)

                                ## Special Contracts
                                - **Order Creation (`POST /api/orders`)**: Requires `Idempotency-Key` header. Equivalent replay returns existing order (`200`); conflicting payload reuse returns `409`. Root JSON includes `id`, `status`, `total`.
                                - **Order Status (`POST /api/orders/{id}/status`)**: `PLACED → ACCEPTED (PAID only) → READY → PICKED_UP → DELIVERED`. Cancellation allowed: `PLACED` (customer/restaurant/admin), `ACCEPTED` (restaurant/admin), `READY` (admin only).
                                - **Payment Webhook (`POST /api/payments/webhook`)**: No JWT. Authenticated via `X-Signature: t=<epochSeconds>,v1=<hexHmacSha256>` over `<timestamp>.<rawBody>`. Rejects forged, stale, mismatched, duplicate, and cancelled-order payments.
                                - **Rider Location (`POST /api/riders/{id}/location`)**: Updates every ~5s. Coordinates validated for Redis GEO range. Presence expires after 60s of silence.
                                - **Dispatch Offers**: Async RabbitMQ dispatch on `READY`, sequential 30s expiry, strict `Order → DispatchOffer → Rider` locking, atomic capacity increment on accept.
                                - **Tracking (`GET /api/orders/{id}/track`)**: Authenticated SSE (`text/event-stream`). Events: `snapshot`, `order_status`, `rider_assigned`, `rider_location`, `eta_updated`, `heartbeat`, `rider_offline`, `tracking_completed`. No live rider data after `DELIVERED`/`CANCELLED`.
                                - **AI Support (`POST /api/support/ask`)**: Customer-scoped Spring AI tool calling with constrained `SupportIntent` output and server-side factual rendering.
                                - **Evaluation Actors (`POST /api/eval/actors`)**: Enabled only when `EVALUATION_ENABLED=true`.
                                """))
                .addSecurityItem(new SecurityRequirement().addList(BEARER_AUTH_SCHEME))
                .components(new Components()
                        .addSecuritySchemes(BEARER_AUTH_SCHEME, new SecurityScheme()
                                .name(BEARER_AUTH_SCHEME)
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")
                                .description("JWT bearer token issued by /api/users/login or /api/eval/actors")));
    }
}
