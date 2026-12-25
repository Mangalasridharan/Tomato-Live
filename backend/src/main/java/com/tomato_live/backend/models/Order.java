package com.tomato_live.backend.models;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
    name = "orders",
    uniqueConstraints = {
        @UniqueConstraint(
            name = "uk_order_customer_idempotency",
            columnNames = {"customer_id", "idempotency_key"}
        )
    },
    indexes = {
        @Index(
            name = "idx_order_customer",
            columnList = "customer_id"
        ),
        @Index(
            name = "idx_order_restaurant_status",
            columnList = "restaurant_id, status"
        ),
        @Index(
            name = "idx_order_rider_status",
            columnList = "rider_id, status"
        ),
        @Index(
            name = "idx_order_dispatch_status",
            columnList = "dispatch_status"
        )
    }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Order {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    // Entity relationships

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "customer_id", nullable = false)
    private User customer;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "restaurant_id", nullable = false)
    private Restaurant restaurant;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "rider_id")
    private Rider assignedRider;

    // Order states

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OrderStatus status = OrderStatus.PLACED;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(
        name = "payment_status",
        nullable = false,
        length = 20
    )
    private PaymentStatus paymentStatus =
            PaymentStatus.PENDING;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(
        name = "dispatch_status",
        nullable = false,
        length = 20
    )
    private DispatchStatus dispatchStatus =
            DispatchStatus.NOT_STARTED;

    @Builder.Default
    @Column(name = "dispatch_generation", nullable = false)
    private int dispatchGeneration = 0;

    // Order details

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal total;

    @Column(name = "delivery_address", nullable = false)
    private String deliveryAddress;

    @Column(name = "delivery_latitude", nullable = false)
    private Double deliveryLatitude;

    @Column(name = "delivery_longitude", nullable = false)
    private Double deliveryLongitude;

    // Idempotency

    @Column(
        name = "idempotency_key",
        nullable = false,
        updatable = false,
        length = 255
    )
    private String idempotencyKey;

    @Column(
        name = "request_hash",
        nullable = false,
        updatable = false,
        length = 64
    )
    private String requestHash;

    // Optimistic locking

    @Version
    private Long version;

    // Timestamps

    @Column(
        name = "created_at",
        nullable = false,
        updatable = false
    )
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "ready_at")
    private Instant readyAt;

    @Column(name = "assigned_at")
    private Instant assignedAt;

    @Column(name = "picked_up_at")
    private Instant pickedUpAt;

    @Column(name = "delivered_at")
    private Instant deliveredAt;

    @PrePersist
    protected void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = Instant.now();
    }
}
