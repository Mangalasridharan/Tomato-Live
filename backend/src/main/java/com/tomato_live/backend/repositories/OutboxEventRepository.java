package com.tomato_live.backend.repositories;

import com.tomato_live.backend.models.OutboxEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

    @Query(
            value = """
                    SELECT * FROM outbox_events
                    WHERE published_at IS NULL
                      AND next_attempt_at <= :now
                      AND (locked_until IS NULL OR locked_until < :now)
                    ORDER BY next_attempt_at ASC, created_at ASC
                    LIMIT :batchSize
                    FOR UPDATE SKIP LOCKED
                    """,
            nativeQuery = true
    )
    List<OutboxEvent> findPendingForClaim(
            @Param("now") Instant now,
            @Param("batchSize") int batchSize
    );

    boolean existsByAggregateIdAndEventTypeAndGeneration(UUID aggregateId, String eventType, Integer generation);

    List<OutboxEvent> findByAggregateId(UUID aggregateId);
}
