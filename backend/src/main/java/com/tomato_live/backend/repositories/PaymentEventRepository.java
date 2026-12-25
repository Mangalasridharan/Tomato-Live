package com.tomato_live.backend.repositories;

import com.tomato_live.backend.models.PaymentEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PaymentEventRepository extends JpaRepository<PaymentEvent, UUID> {

    Optional<PaymentEvent> findByExternalEventId(String externalEventId);

    boolean existsByExternalEventId(String externalEventId);

    List<PaymentEvent> findByOrderId(UUID orderId);
}
