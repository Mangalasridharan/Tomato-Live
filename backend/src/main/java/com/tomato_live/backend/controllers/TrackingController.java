package com.tomato_live.backend.controllers;

import com.tomato_live.backend.models.User;
import com.tomato_live.backend.services.OrderService.ForbiddenException;
import com.tomato_live.backend.services.OrderService.ResourceNotFoundException;
import com.tomato_live.backend.services.TrackingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;
import java.util.UUID;

@Tag(name = "Tracking", description = "Real-time SSE order tracking")
@RestController
@RequestMapping("/api/orders")
public class TrackingController {

    private final TrackingService trackingService;

    public TrackingController(TrackingService trackingService) {
        this.trackingService = trackingService;
    }

    @Operation(
            summary = "Stream live order tracking events (SSE)",
            description = "Owning CUSTOMER only. Returns `text/event-stream` with named events: `snapshot`, `order_status`, `rider_assigned`, `rider_location`, `eta_updated`, `heartbeat`, `rider_offline`, `tracking_completed`. Terminal orders (`DELIVERED`/`CANCELLED`) return a safe final snapshot with `rider: null` and close immediately."
    )
    @ApiResponse(responseCode = "200", description = "SSE stream opened", content = @Content(mediaType = MediaType.TEXT_EVENT_STREAM_VALUE))
    @ApiResponse(responseCode = "401", description = "Unauthenticated")
    @ApiResponse(responseCode = "403", description = "Caller is not the owning CUSTOMER")
    @ApiResponse(responseCode = "404", description = "Order not found")
    @GetMapping(value = "/{id}/track", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<?> trackOrder(
            @AuthenticationPrincipal User currentUser,
            @PathVariable UUID id
    ) {
        try {
            SseEmitter emitter = trackingService.subscribe(id, currentUser);
            return ResponseEntity.ok()
                    .header(HttpHeaders.CACHE_CONTROL, "no-cache")
                    .header("X-Accel-Buffering", "no")
                    .contentType(MediaType.TEXT_EVENT_STREAM)
                    .body(emitter);
        } catch (ForbiddenException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("error", e.getMessage()));
        } catch (ResourceNotFoundException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("error", e.getMessage()));
        }
    }
}
