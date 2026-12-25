package com.tomato_live.backend.dto;

public record LoginRequest(
        String email,
        String password
) {
}
