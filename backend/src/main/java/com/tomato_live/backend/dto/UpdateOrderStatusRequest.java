package com.tomato_live.backend.dto;

import com.tomato_live.backend.models.OrderStatus;

public record UpdateOrderStatusRequest(
        OrderStatus status
) {
}
