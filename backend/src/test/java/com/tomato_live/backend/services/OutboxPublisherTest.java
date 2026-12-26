package com.tomato_live.backend.services;

import com.tomato_live.backend.dto.DispatchEvent;
import com.tomato_live.backend.models.OutboxEvent;
import com.tomato_live.backend.repositories.OutboxEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OutboxPublisherTest {

    @Mock private OutboxEventRepository outboxEventRepository;
    @Mock private RabbitTemplate rabbitTemplate;
    @Mock private PlatformTransactionManager transactionManager;

    private OutboxPublisher publisher;

    @BeforeEach
    void setUp() {
        lenient().when(transactionManager.getTransaction(any())).thenAnswer(inv -> new SimpleTransactionStatus());
        lenient().when(outboxEventRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(outboxEventRepository.save(any(OutboxEvent.class))).thenAnswer(inv -> inv.getArgument(0));
        publisher = new OutboxPublisher(outboxEventRepository, rabbitTemplate, transactionManager, 50);
    }

    @Test
    void confirmedPublishMarksEventPublishedAndClearsLease() {
        OutboxEvent event = OutboxEvent.builder()
                .id(UUID.randomUUID())
                .eventType(DispatchEvent.TYPE_DISPATCH_ORDER)
                .aggregateId(UUID.randomUUID())
                .payload("{}")
                .nextAttemptAt(Instant.now())
                .build();
        when(outboxEventRepository.findPendingForClaim(any(Instant.class), eq(50))).thenReturn(List.of(event));
        when(outboxEventRepository.findById(event.getId())).thenReturn(Optional.of(event));
        doAnswer(inv -> {
            CorrelationData cd = inv.getArgument(3);
            cd.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).convertAndSend(anyString(), anyString(), anyString(), any(CorrelationData.class));

        int published = publisher.publishPendingEvents();

        assertEquals(1, published);
        assertNotNull(event.getPublishedAt());
        assertNull(event.getLockedUntil());
    }

    @Test
    void unavailableBrokerSchedulesRetryWithoutMarkingPublished() {
        OutboxEvent event = OutboxEvent.builder()
                .id(UUID.randomUUID())
                .eventType(DispatchEvent.TYPE_DISPATCH_ORDER)
                .aggregateId(UUID.randomUUID())
                .payload("{}")
                .attempts(0)
                .nextAttemptAt(Instant.now())
                .build();
        when(outboxEventRepository.findPendingForClaim(any(Instant.class), eq(50))).thenReturn(List.of(event));
        when(outboxEventRepository.findById(event.getId())).thenReturn(Optional.of(event));
        doThrow(new AmqpConnectException(new RuntimeException("broker down")))
                .when(rabbitTemplate).convertAndSend(anyString(), anyString(), anyString(), any(CorrelationData.class));

        int published = publisher.publishPendingEvents();

        assertEquals(0, published);
        assertNull(event.getPublishedAt());
        assertEquals(1, event.getAttempts());
        assertNull(event.getLockedUntil());
        assertTrue(event.getNextAttemptAt().isAfter(Instant.now()));
    }
}
