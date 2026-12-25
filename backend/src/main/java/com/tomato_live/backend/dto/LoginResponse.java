package com.tomato_live.backend.dto;

public record LoginResponse(
        String token,
        UserResponse user
) {
}
