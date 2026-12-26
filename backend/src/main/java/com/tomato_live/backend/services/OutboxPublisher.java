package com.tomato_live.backend.services;

import com.tomato_live.backend.config.RabbitMQConfig;
import com.tomato_live.backend.dto.DispatchEvent;
import com.tomato_live.backend.models.OutboxEvent;
import com.tomato_live.backend.repositories.OutboxEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Service
@ConditionalOnProperty(name = "app.dispatch.enabled", havingValue = "true", matchIfMissing = true)
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private static final long CLAIM_LEASE_SECONDS = 30L;
    private static final long CONFIRM_TIMEOUT_SECONDS = 5L;
    private static final long MAX_BACKOFF_SECONDS = 60L;

    private final OutboxEventRepository outboxEventRepository;
    private final RabbitTemplate rabbitTemplate;
    private final TransactionTemplate txTemplate;
    private final int batchSize;

    public OutboxPublisher(
            OutboxEventRepository outboxEventRepository,
            RabbitTemplate rabbitTemplate,
            PlatformTransactionManager transactionManager,
            @Value("${app.dispatch.outbox.batch-size:50}") int batchSize
    ) {
        this.outboxEventRepository = outboxEventRepository;
        this.rabbitTemplate = rabbitTemplate;
        this.batchSize = batchSize;

        this.txTemplate = new TransactionTemplate(transactionManager);
        this.txTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Scheduled(fixedDelayString = "${app.dispatch.outbox.poll-ms:1000}")
    public int publishPendingEvents() {
        List<OutboxEvent> claimed = claimBatch();
        int publishedCount = 0;

        // Publish OUTSIDE any PostgreSQL transaction so row locks are never held during broker I/O.
        // PostgreSQL next_attempt_at is the authoritative scheduler; only due events are claimed.
        for (OutboxEvent event : claimed) {
            boolean confirmed = sendWithConfirm(event);
            if (confirmed) {
                markPublished(event);
                publishedCount++;
            } else {
                markRetry(event);
            }
        }
        return publishedCount;
    }

    private List<OutboxEvent> claimBatch() {
        List<OutboxEvent> result = txTemplate.execute(status -> {
            Instant now = Instant.now();
            List<OutboxEvent> events = outboxEventRepository.findPendingForClaim(now, batchSize);
            if (events.isEmpty()) {
                return List.of();
            }
            Instant leaseUntil = now.plusSeconds(CLAIM_LEASE_SECONDS);
            for (OutboxEvent event : events) {
                event.setLockedUntil(leaseUntil);
            }
            return outboxEventRepository.saveAll(events);
        });
        return result != null ? result : List.of();
    }

    private boolean sendWithConfirm(OutboxEvent event) {
        try {
            String routingKey = resolveRoutingKey(event.getEventType());
            CorrelationData correlation = new CorrelationData(event.getId().toString());

            rabbitTemplate.convertAndSend(
                    RabbitMQConfig.DISPATCH_EXCHANGE,
                    routingKey,
                    event.getPayload(),
                    correlation
            );

            CorrelationData.Confirm confirm = correlation.getFuture()
                    .get(CONFIRM_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            return confirm != null && confirm.ack() && correlation.getReturned() == null;
        } catch (Exception ex) {
            log.warn("Failed to publish outbox event {} ({}): {}",
                    event.getId(), event.getEventType(), ex.getMessage());
            return false;
        }
    }

    private String resolveRoutingKey(String eventType) {
        return switch (eventType) {
            case DispatchEvent.TYPE_DISPATCH_ORDER -> RabbitMQConfig.ORDER_DISPATCH_ROUTING_KEY;
            case DispatchEvent.TYPE_DISPATCH_EXPIRY -> RabbitMQConfig.OFFER_EXPIRY_ROUTING_KEY;
            default -> throw new IllegalArgumentException("Unsupported outbox eventType: " + eventType);
        };
    }

    private void markPublished(OutboxEvent event) {
        txTemplate.executeWithoutResult(status -> outboxEventRepository.findById(event.getId()).ifPresent(row -> {
            row.setPublishedAt(Instant.now());
            row.setLockedUntil(null);
            outboxEventRepository.save(row);
        }));
    }

    private void markRetry(OutboxEvent event) {
        txTemplate.executeWithoutResult(status -> outboxEventRepository.findById(event.getId()).ifPresent(row -> {
            int nextAttempts = row.getAttempts() + 1;
            long backoffSeconds = Math.min(MAX_BACKOFF_SECONDS, 1L << Math.min(nextAttempts, 6));
            row.setAttempts(nextAttempts);
            row.setNextAttemptAt(Instant.now().plusSeconds(backoffSeconds));
            row.setLockedUntil(null);
            outboxEventRepository.save(row);
        }));
    }
}
