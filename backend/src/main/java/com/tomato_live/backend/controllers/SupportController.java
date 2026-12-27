package com.tomato_live.backend.controllers;

import com.tomato_live.backend.dto.SupportRequest;
import com.tomato_live.backend.dto.SupportResponse;
import com.tomato_live.backend.models.User;
import com.tomato_live.backend.services.OrderService.ForbiddenException;
import com.tomato_live.backend.services.OrderService.ResourceNotFoundException;
import com.tomato_live.backend.services.SupportService;
import com.tomato_live.backend.services.SupportService.SupportUnavailableException;
import io.swagger.v3.oas.annotations.Operation;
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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@Tag(name = "Support", description = "Grounded AI-powered customer order support")
@RestController
@RequestMapping("/api/support")
public class SupportController {

    private final SupportService supportService;

    public SupportController(SupportService supportService) {
        this.supportService = supportService;
    }

    @Operation(
            summary = "Ask AI customer support about an owned order",
            description = "Owning CUSTOMER only. Uses Spring AI Google Gemini tool calling with constrained `SupportIntent` output and deterministic server-side factual rendering. Falls back deterministically (`aiGenerated: false`) if Gemini fails or tools are skipped."
    )
    @ApiResponse(responseCode = "200", description = "Grounded support answer returned",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = SupportResponse.class)))
    @ApiResponse(responseCode = "400", description = "Missing/blank/too-long question or malformed JSON")
    @ApiResponse(responseCode = "401", description = "Unauthenticated")
    @ApiResponse(responseCode = "403", description = "Caller is not the owning CUSTOMER")
    @ApiResponse(responseCode = "404", description = "Order not found")
    @ApiResponse(responseCode = "503", description = "AI support unavailable and fallback disabled")
    @PostMapping("/ask")
    public ResponseEntity<?> ask(
            @AuthenticationPrincipal User currentUser,
            @RequestBody SupportRequest request
    ) {
        try {
            SupportResponse response = supportService.ask(request, currentUser);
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
        } catch (SupportUnavailableException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("error", e.getMessage()));
        }
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> handleMalformedJson(HttpMessageNotReadableException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Map.of("error", "Malformed JSON request or invalid field value"));
    }
}
