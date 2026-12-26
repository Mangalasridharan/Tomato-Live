package com.tomato_live.backend.controllers;

import com.tomato_live.backend.dto.CreateOrderRequest;
import com.tomato_live.backend.dto.OrderResponse;
import com.tomato_live.backend.dto.UpdateOrderStatusRequest;
import com.tomato_live.backend.models.User;
import com.tomato_live.backend.services.OrderService;
import com.tomato_live.backend.services.OrderService.CreateOrderResult;
import com.tomato_live.backend.services.OrderService.ForbiddenException;
import com.tomato_live.backend.services.OrderService.IdempotencyConflictException;
import com.tomato_live.backend.services.OrderService.InvalidTransitionException;
import com.tomato_live.backend.services.OrderService.ResourceNotFoundException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

@Tag(name = "Orders", description = "Order creation, retrieval, and lifecycle transitions")
@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    @Operation(
            summary = "Create an order (idempotent)",
            description = "CUSTOMER only. Requires `Idempotency-Key` header. Equivalent replay returns existing order (200); conflicting reuse returns 409. Total is calculated server-side from stored menu prices."
    )
    @ApiResponse(responseCode = "201", description = "Order created",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = OrderResponse.class)))
    @ApiResponse(responseCode = "200", description = "Equivalent idempotent replay",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = OrderResponse.class)))
    @ApiResponse(responseCode = "400", description = "Invalid request or missing Idempotency-Key")
    @ApiResponse(responseCode = "401", description = "Unauthenticated")
    @ApiResponse(responseCode = "403", description = "Caller is not a CUSTOMER")
    @ApiResponse(responseCode = "404", description = "Restaurant not found")
    @ApiResponse(responseCode = "409", description = "Idempotency-Key reused with different payload")
    @PostMapping
    public ResponseEntity<?> createOrder(
            @AuthenticationPrincipal User currentUser,
            @Parameter(description = "Unique idempotency key per customer order attempt", required = true)
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody CreateOrderRequest request
    ) {
        try {
            CreateOrderResult result = orderService.createOrder(currentUser, idempotencyKey, request);
            HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
            return ResponseEntity.status(status).body(result.response());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(Map.of("error", e.getMessage()));
        } catch (ForbiddenException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", e.getMessage()));
        } catch (ResourceNotFoundException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", e.getMessage()));
        } catch (IdempotencyConflictException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("error", e.getMessage()));
        }
    }

    @Operation(
            summary = "Get order by ID",
            description = "Accessible by owning customer, owning restaurant, assigned rider, or ADMIN."
    )
    @ApiResponse(responseCode = "200", description = "Order returned at root level",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = OrderResponse.class)))
    @ApiResponse(responseCode = "401", description = "Unauthenticated")
    @ApiResponse(responseCode = "403", description = "Unauthorized caller")
    @ApiResponse(responseCode = "404", description = "Order not found")
    @GetMapping("/{id}")
    public ResponseEntity<?> getOrderById(
            @AuthenticationPrincipal User currentUser,
            @PathVariable UUID id
    ) {
        try {
            OrderResponse response = orderService.getOrderById(id, currentUser);
            return ResponseEntity.ok(response);
        } catch (ForbiddenException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", e.getMessage()));
        } catch (ResourceNotFoundException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", e.getMessage()));
        }
    }

    @Operation(
            summary = "Update order status",
            description = "Transitions: PLACED→ACCEPTED (PAID, owning restaurant), ACCEPTED→READY (owning restaurant, enqueues async dispatch), READY→PICKED_UP (assigned rider), PICKED_UP→DELIVERED (assigned rider, releases capacity). Cancellation: PLACED (customer/restaurant/admin), ACCEPTED (restaurant/admin), READY (admin only)."
    )
    @ApiResponse(responseCode = "200", description = "Order transitioned",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = OrderResponse.class)))
    @ApiResponse(responseCode = "400", description = "Missing/invalid status or malformed JSON")
    @ApiResponse(responseCode = "401", description = "Unauthenticated")
    @ApiResponse(responseCode = "403", description = "Unauthorized role or ownership")
    @ApiResponse(responseCode = "404", description = "Order not found")
    @ApiResponse(responseCode = "409", description = "Illegal/repeated transition, terminal state, or unpaid acceptance")
    @PostMapping("/{id}/status")
    public ResponseEntity<?> updateOrderStatus(
            @AuthenticationPrincipal User currentUser,
            @PathVariable UUID id,
            @RequestBody UpdateOrderStatusRequest request
    ) {
        try {
            OrderResponse response = orderService.updateOrderStatus(id, request, currentUser);
            return ResponseEntity.ok(response);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(Map.of("error", e.getMessage()));
        } catch (ForbiddenException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", e.getMessage()));
        } catch (ResourceNotFoundException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", e.getMessage()));
        } catch (InvalidTransitionException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("error", e.getMessage()));
        }
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> handleMalformedJson(HttpMessageNotReadableException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Map.of("error", "Malformed JSON request or invalid field value"));
    }
}
