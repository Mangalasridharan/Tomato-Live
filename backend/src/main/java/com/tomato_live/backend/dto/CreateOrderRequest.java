package com.tomato_live.backend.dto;

import java.util.List;
import java.util.UUID;

public record CreateOrderRequest(
        UUID restaurantId,
        List<OrderItemInput> items,
        String deliveryAddress,
        Double deliveryLatitude,
        Double deliveryLongitude
) {
    public record OrderItemInput(
            UUID menuItemId,
            Integer quantity
    ) {
    }
}
