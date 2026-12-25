package com.tomato_live.backend.models;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
    name = "payment_events",
    indexes = {
        @Index(
            name = "idx_payment_event_order",
            columnList = "order_id"
        )
    }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PaymentEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(
        name = "external_event_id",
        nullable = false,
        unique = true,
        updatable = false,
        length = 255
    )
    private String externalEventId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    private Order order;

    @Column(
        name = "event_type",
        nullable = false,
        length = 100
    )
    private String eventType;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(
        name = "processed_at",
        nullable = false,
        updatable = false
    )
    private Instant processedAt;

    @PrePersist
    protected void onCreate() {
        this.processedAt = Instant.now();
    }
}
