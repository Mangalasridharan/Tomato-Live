package com.tomato_live.backend.dto;

import com.tomato_live.backend.models.DispatchStatus;
import com.tomato_live.backend.models.Order;
import com.tomato_live.backend.models.OrderItem;
import com.tomato_live.backend.models.OrderStatus;
import com.tomato_live.backend.models.PaymentStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record OrderResponse(
        UUID id,
        UUID restaurantId,
        UUID customerId,
        UUID assignedRiderId,
        OrderStatus status,
        PaymentStatus paymentStatus,
        DispatchStatus dispatchStatus,
        BigDecimal total,
        String deliveryAddress,
        Double deliveryLatitude,
        Double deliveryLongitude,
        List<OrderItemResponse> items,
        Instant createdAt,
        Instant updatedAt
) {
    public record OrderItemResponse(
            UUID id,
            UUID menuItemId,
            String itemName,
            int quantity,
            BigDecimal unitPrice
    ) {
        public static OrderItemResponse from(OrderItem item) {
            return new OrderItemResponse(
                    item.getId(),
                    item.getMenuItem().getId(),
                    item.getItemName(),
                    item.getQuantity(),
                    item.getUnitPrice()
            );
        }
    }

    public static OrderResponse from(Order order, List<OrderItem> orderItems) {
        return new OrderResponse(
                order.getId(),
                order.getRestaurant().getId(),
                order.getCustomer().getId(),
                order.getAssignedRider() != null ? order.getAssignedRider().getId() : null,
                order.getStatus(),
                order.getPaymentStatus(),
                order.getDispatchStatus(),
                order.getTotal(),
                order.getDeliveryAddress(),
                order.getDeliveryLatitude(),
                order.getDeliveryLongitude(),
                orderItems.stream().map(OrderItemResponse::from).toList(),
                order.getCreatedAt(),
                order.getUpdatedAt()
        );
    }
}
