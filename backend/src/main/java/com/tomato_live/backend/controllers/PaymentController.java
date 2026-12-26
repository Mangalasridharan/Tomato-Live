package com.tomato_live.backend.controllers;

import com.tomato_live.backend.dto.PaymentWebhookRequest;
import com.tomato_live.backend.services.PaymentService;
import com.tomato_live.backend.services.PaymentService.DuplicateEventException;
import com.tomato_live.backend.services.PaymentService.PaymentConflictException;
import com.tomato_live.backend.services.PaymentService.ResourceNotFoundException;
import com.tomato_live.backend.services.WebhookSignatureService.InvalidSignatureException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@Tag(name = "Payments", description = "Signed payment provider webhook processing")
@RestController
@RequestMapping("/api/payments")
public class PaymentController {

    private final PaymentService paymentService;

    public PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    @Operation(
            summary = "Process signed payment webhook",
            description = "Public endpoint (no JWT). Authenticated via `X-Signature: t=<epochSeconds>,v1=<hexHmacSha256>` over `<timestamp>.<rawBody>`. Verifies freshness, amount equality, event idempotency, and rejects payments for CANCELLED orders.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    required = true,
                    description = "Raw JSON payment webhook payload (signature verified over exact raw request bytes before parsing)",
                    content = @Content(
                            mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = PaymentWebhookRequest.class)
                    )
            )
    )
    @SecurityRequirements
    @ApiResponse(
            responseCode = "200",
            description = "Payment event processed",
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    examples = @ExampleObject(
                            value = "{\"status\":\"processed\",\"eventId\":\"evt_example_123\",\"orderId\":\"44444444-4444-4444-4444-444444444444\",\"orderStatus\":\"PLACED\",\"paymentStatus\":\"PAID\"}"
                    )
            )
    )
    @ApiResponse(responseCode = "400", description = "Invalid payload, unsupported event type, or amount mismatch")
    @ApiResponse(responseCode = "401", description = "Missing, malformed, expired, or invalid HMAC signature")
    @ApiResponse(responseCode = "404", description = "Order not found")
    @ApiResponse(responseCode = "409", description = "Duplicate event ID, already paid, or cancelled order")
    @PostMapping("/webhook")
    public ResponseEntity<Map<String, Object>> handleWebhook(
            @RequestBody(required = false) byte[] rawBody,
            @Parameter(description = "HMAC-SHA256 signature header formatted as t=<epochSeconds>,v1=<hex>", required = true)
            @RequestHeader(value = "X-Signature", required = false) String signatureHeader
    ) {
        try {
            Map<String, Object> result = paymentService.processWebhook(rawBody, signatureHeader);
            return ResponseEntity.ok(result);
        } catch (InvalidSignatureException e) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", e.getMessage()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(Map.of("error", e.getMessage()));
        } catch (ResourceNotFoundException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", e.getMessage()));
        } catch (DuplicateEventException | PaymentConflictException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("error", e.getMessage()));
        }
    }
}
