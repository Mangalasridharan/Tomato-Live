package com.tomato_live.backend.controllers;

import com.tomato_live.backend.dto.OfferAcceptResponse;
import com.tomato_live.backend.dto.RiderLocationRequest;
import com.tomato_live.backend.dto.RiderLocationResponse;
import com.tomato_live.backend.dto.RiderOffersResponse;
import com.tomato_live.backend.models.User;
import com.tomato_live.backend.services.DispatchOfferService;
import com.tomato_live.backend.services.DispatchOfferService.OfferConflictException;
import com.tomato_live.backend.services.RiderLocationService;
import com.tomato_live.backend.services.RiderLocationService.ForbiddenException;
import com.tomato_live.backend.services.RiderLocationService.RedisUnavailableException;
import com.tomato_live.backend.services.RiderLocationService.ResourceNotFoundException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

@Tag(name = "Riders", description = "Rider location pings and dispatch offer management")
@RestController
@RequestMapping("/api/riders")
public class RiderController {

    private final RiderLocationService riderLocationService;
    private final DispatchOfferService dispatchOfferService;

    public RiderController(
            RiderLocationService riderLocationService,
            DispatchOfferService dispatchOfferService
    ) {
        this.riderLocationService = riderLocationService;
        this.dispatchOfferService = dispatchOfferService;
    }

    @Operation(
            summary = "List active pending offers for a rider",
            description = "Owning RIDER only. Returns only PENDING, unexpired offers for READY unassigned orders. Root JSON shape: `{ \"offers\": [{ \"offer_id\": \"...\", \"order_id\": \"...\" }] }`."
    )
    @ApiResponse(responseCode = "200", description = "Active offers returned",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = RiderOffersResponse.class)))
    @ApiResponse(responseCode = "401", description = "Unauthenticated")
    @ApiResponse(responseCode = "403", description = "Wrong role or another rider's profile")
    @ApiResponse(responseCode = "404", description = "Rider profile not found")
    @GetMapping("/{id}/offers")
    public ResponseEntity<?> getOffers(
            @AuthenticationPrincipal User currentUser,
            @PathVariable UUID id
    ) {
        try {
            RiderOffersResponse response = dispatchOfferService.getActiveOffersForRider(id, currentUser);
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
            summary = "Accept a pending dispatch offer",
            description = "Owning RIDER only. Atomically locks Order→DispatchOffer→Rider, checks persisted expiresAt, presence freshness, and activeOrders < capacity. Order remains READY until PICKED_UP."
    )
    @ApiResponse(responseCode = "200", description = "Offer accepted and rider assigned",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = OfferAcceptResponse.class)))
    @ApiResponse(responseCode = "401", description = "Unauthenticated")
    @ApiResponse(responseCode = "403", description = "Wrong role or unauthorized rider/offer")
    @ApiResponse(responseCode = "404", description = "Rider or offer not found")
    @ApiResponse(responseCode = "409", description = "Expired, already accepted, cancelled, full capacity, offline, or order already assigned")
    @PostMapping("/{id}/offers/{offerId}/accept")
    public ResponseEntity<?> acceptOffer(
            @AuthenticationPrincipal User currentUser,
            @PathVariable UUID id,
            @PathVariable UUID offerId
    ) {
        try {
            OfferAcceptResponse response = dispatchOfferService.acceptOffer(id, offerId, currentUser);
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
        } catch (OfferConflictException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("error", e.getMessage()));
        }
    }

    @Operation(
            summary = "Update rider live location",
            description = "Owning RIDER only. Updates Redis GEO index (`tomato:riders:geo`), latest location hash, and 60s presence TTL atomically via Lua. Full-capacity riders remain allowed to send pings."
    )
    @ApiResponse(responseCode = "200", description = "Location updated",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = RiderLocationResponse.class)))
    @ApiResponse(responseCode = "400", description = "Missing or out-of-range coordinates (Redis GEO bounds)")
    @ApiResponse(responseCode = "401", description = "Unauthenticated")
    @ApiResponse(responseCode = "403", description = "Wrong role, other rider, disabled account, or inactive profile")
    @ApiResponse(responseCode = "404", description = "Rider profile not found")
    @ApiResponse(responseCode = "503", description = "Redis temporarily unavailable")
    @PostMapping("/{id}/location")
    public ResponseEntity<?> updateLocation(
            @AuthenticationPrincipal User currentUser,
            @PathVariable UUID id,
            @RequestBody RiderLocationRequest request
    ) {
        try {
            RiderLocationResponse response = riderLocationService.updateLocation(id, request, currentUser);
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
        } catch (RedisUnavailableException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("error", e.getMessage()));
        }
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> handleMalformedJson(HttpMessageNotReadableException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Map.of("error", "Malformed JSON request or invalid field value"));
    }

    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    public ResponseEntity<Map<String, String>> handleOptimisticLock(ObjectOptimisticLockingFailureException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(Map.of("error", "Concurrent modification conflict, please retry"));
    }
}
