package com.tomato_live.backend.dto;

import com.tomato_live.backend.models.UserRole;

public record RegisterRequest(
        String name,
        String email,
        String password,
        UserRole role
) {
}
