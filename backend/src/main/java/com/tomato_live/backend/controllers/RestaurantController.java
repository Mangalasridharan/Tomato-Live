package com.tomato_live.backend.controllers;

import com.tomato_live.backend.dto.MenuItemResponse;
import com.tomato_live.backend.dto.RestaurantResponse;
import com.tomato_live.backend.response.ApiResponse;
import com.tomato_live.backend.services.RestaurantService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/restaurants")
public class RestaurantController {

    private final RestaurantService restaurantService;

    @Autowired
    public RestaurantController(RestaurantService restaurantService) {
        this.restaurantService = restaurantService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<List<RestaurantResponse>>> getActiveRestaurants() {
        List<RestaurantResponse> restaurants = restaurantService.getActiveRestaurants();
        return ResponseEntity.ok(ApiResponse.success("Restaurants fetched successfully", restaurants));
    }

    @GetMapping("/{restaurantId}")
    public ResponseEntity<ApiResponse<RestaurantResponse>> getRestaurantById(@PathVariable UUID restaurantId) {
        try {
            RestaurantResponse restaurant = restaurantService.getRestaurantById(restaurantId);
            return ResponseEntity.ok(ApiResponse.success("Restaurant fetched successfully", restaurant));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(ApiResponse.error(e.getMessage(), null));
        }
    }

    @GetMapping("/{restaurantId}/menu")
    public ResponseEntity<ApiResponse<List<MenuItemResponse>>> getMenuByRestaurantId(@PathVariable UUID restaurantId) {
        try {
            List<MenuItemResponse> menu = restaurantService.getMenuByRestaurantId(restaurantId);
            return ResponseEntity.ok(ApiResponse.success("Menu fetched successfully", menu));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(ApiResponse.error(e.getMessage(), null));
        }
    }
}
