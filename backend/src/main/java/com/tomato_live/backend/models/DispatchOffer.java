package com.tomato_live.backend.models;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
    name = "dispatch_offers",
    indexes = {
        @Index(
            name = "idx_offer_order_status",
            columnList = "order_id, status"
        ),
        @Index(
            name = "idx_offer_rider_status",
            columnList = "rider_id, status"
        ),
        @Index(
            name = "idx_offer_status_expiry",
            columnList = "status, expires_at"
        )
    },
    uniqueConstraints = {
        @UniqueConstraint(
            name = "uk_offer_order_attempt",
            columnNames = {"order_id", "attempt_number"}
        )
    }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DispatchOffer {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    private Order order;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "rider_id", nullable = false)
    private Rider rider;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OfferStatus status = OfferStatus.PENDING;

    @Column(name = "attempt_number", nullable = false)
    private int attemptNumber;

    @Column(name = "distance_meters", nullable = false)
    private Double distanceMeters;

    @Column(
        name = "created_at",
        nullable = false,
        updatable = false
    )
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "responded_at")
    private Instant respondedAt;

    @Version
    private Long version;

    @PrePersist
    protected void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }

        if (this.expiresAt == null) {
            this.expiresAt = this.createdAt.plusSeconds(30);
        }
    }

    public boolean isExpired() {
        return !Instant.now().isBefore(expiresAt);
    }
}
