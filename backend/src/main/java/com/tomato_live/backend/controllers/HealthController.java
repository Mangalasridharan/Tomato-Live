package com.tomato_live.backend.controllers;

import com.tomato_live.backend.response.ApiResponse;
import jakarta.persistence.EntityManager;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/health")
public class HealthController {

    private final EntityManager entityManager;

    public HealthController(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<Map<String, Object>>> checkHealth() {
        try {
            entityManager.createNativeQuery("SELECT 1").getSingleResult();
            return ResponseEntity.ok(ApiResponse.success(
                    "Service is healthy",
                    Map.of(
                            "status", "UP",
                            "database", "UP"
                    )
            ));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(ApiResponse.error(
                    "Database connection failed",
                    Map.of(
                            "status", "DOWN",
                            "database", "DOWN",
                            "error", e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()
                    )
            ));
        }
    }
}
