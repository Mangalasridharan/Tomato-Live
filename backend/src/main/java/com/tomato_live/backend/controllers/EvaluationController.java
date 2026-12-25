package com.tomato_live.backend.controllers;

import com.tomato_live.backend.dto.EvaluationRequest;
import com.tomato_live.backend.dto.EvaluationResponse;
import com.tomato_live.backend.services.EvaluationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@Tag(name = "Evaluation", description = "Automated competition evaluation bootstrap hook")
@RestController
@RequestMapping("/api/eval")
@ConditionalOnProperty(name = "app.evaluation.enabled", havingValue = "true")
public class EvaluationController {

    private final EvaluationService evaluationService;

    public EvaluationController(EvaluationService evaluationService) {
        this.evaluationService = evaluationService;
    }

    @Operation(
            summary = "Create evaluation actors",
            description = "Available only when `EVALUATION_ENABLED=true`. Returns `User.id` for customers, `Restaurant.id` for restaurants, and `Rider.id` for riders, each with a JWT issued for its underlying `User`."
    )
    @SecurityRequirements
    @ApiResponse(responseCode = "200", description = "Actors created",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = EvaluationResponse.class)))
    @ApiResponse(responseCode = "400", description = "Invalid counts, coordinates, or capacity")
    @PostMapping("/actors")
    public ResponseEntity<?> createActors(@RequestBody EvaluationRequest request) {
        try {
            EvaluationResponse response = evaluationService.createActors(request);
            return ResponseEntity.ok(response);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(Map.of("error", e.getMessage()));
        }
    }
}
