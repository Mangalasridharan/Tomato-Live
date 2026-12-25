package com.tomato_live.backend.controllers;

import com.tomato_live.backend.dto.LoginRequest;
import com.tomato_live.backend.dto.LoginResponse;
import com.tomato_live.backend.dto.RegisterRequest;
import com.tomato_live.backend.dto.UserResponse;
import com.tomato_live.backend.models.User;
import com.tomato_live.backend.response.ApiResponse;
import com.tomato_live.backend.security.JwtService;
import com.tomato_live.backend.services.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Users", description = "Public authentication endpoints")
@RestController
@RequestMapping("/api/users")
public class UserController {

    private final UserService userService;
    private final JwtService jwtService;

    @Autowired
    public UserController(UserService userService, JwtService jwtService) {
        this.userService = userService;
        this.jwtService = jwtService;
    }

    @Operation(summary = "Register a new user account", description = "Public endpoint (no JWT). ADMIN self-registration is rejected.")
    @SecurityRequirements
    @PostMapping("/register")
    public ResponseEntity<ApiResponse<UserResponse>> register(@RequestBody RegisterRequest request) {
        try {
            User user = userService.register(
                    request.name(),
                    request.email(),
                    request.password(),
                    request.role()
            );
            return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(
                    "User registered successfully",
                    UserResponse.from(user)
            ));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(ApiResponse.error(e.getMessage(), null));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(ApiResponse.error(e.getMessage(), null));
        }
    }

    @Operation(summary = "Authenticate and issue JWT bearer token", description = "Public endpoint (no JWT).")
    @SecurityRequirements
    @PostMapping("/login")
    public ResponseEntity<ApiResponse<LoginResponse>> login(@RequestBody LoginRequest request) {
        try {
            User user = userService.login(request.email(), request.password());
            String token = jwtService.generateToken(user);
            return ResponseEntity.ok(ApiResponse.success(
                    "Login successful",
                    new LoginResponse(token, UserResponse.from(user))
            ));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(ApiResponse.error(e.getMessage(), null));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(ApiResponse.error(e.getMessage(), null));
        }
    }
}
