package com.tomato_live.backend.services;

import com.tomato_live.backend.config.RabbitMQConfig;
import com.tomato_live.backend.dto.DispatchEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnProperty(name = "app.dispatch.enabled", havingValue = "true", matchIfMissing = true)
public class DispatchWorker {

    private static final Logger log = LoggerFactory.getLogger(DispatchWorker.class);

    private final DispatchService dispatchService;
    private final ObjectMapper objectMapper;

    public DispatchWorker(DispatchService dispatchService, ObjectMapper objectMapper) {
        this.dispatchService = dispatchService;
        this.objectMapper = objectMapper;
    }

    @RabbitListener(
            id = "orderDispatchListener",
            queues = RabbitMQConfig.ORDER_DISPATCH_QUEUE,
            concurrency = "${app.dispatch.worker-concurrency:4-6}"
    )
    public void onOrderDispatch(String payload) {
        DispatchEvent event = parseEvent(payload);
        if (event == null || event.orderId() == null) {
            log.warn("dispatch_worker outcome=malformed_message queue={} thread={}",
                    RabbitMQConfig.ORDER_DISPATCH_QUEUE, Thread.currentThread().getName());
            return;
        }
        long startNanos = System.nanoTime();
        try {
            dispatchService.processDispatch(event);
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
            log.debug("dispatch_worker outcome=processed orderId={} generation={} retryCount={} durationMs={} thread={}",
                    event.orderId(), event.generation(), event.retryCount(), durationMs, Thread.currentThread().getName());
        } catch (RuntimeException ex) {
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
            log.warn("dispatch_worker outcome=failed orderId={} generation={} retryCount={} durationMs={} thread={} error={}",
                    event.orderId(), event.generation(), event.retryCount(), durationMs,
                    Thread.currentThread().getName(), ex.getClass().getSimpleName());
            throw ex;
        }
    }

    @RabbitListener(
            id = "offerExpiryListener",
            queues = RabbitMQConfig.OFFER_EXPIRY_QUEUE,
            concurrency = "${app.dispatch.expiry-concurrency:1-2}"
    )
    public void onOfferExpiry(String payload) {
        DispatchEvent event = parseEvent(payload);
        if (event == null || event.offerId() == null) {
            log.warn("dispatch_expiry outcome=malformed_message queue={} thread={}",
                    RabbitMQConfig.OFFER_EXPIRY_QUEUE, Thread.currentThread().getName());
            return;
        }
        long startNanos = System.nanoTime();
        try {
            dispatchService.processExpiry(event.offerId());
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
            log.debug("dispatch_expiry outcome=processed orderId={} offerId={} generation={} durationMs={} thread={}",
                    event.orderId(), event.offerId(), event.generation(), durationMs, Thread.currentThread().getName());
        } catch (RuntimeException ex) {
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
            log.warn("dispatch_expiry outcome=failed orderId={} offerId={} generation={} durationMs={} thread={} error={}",
                    event.orderId(), event.offerId(), event.generation(), durationMs,
                    Thread.currentThread().getName(), ex.getClass().getSimpleName());
            throw ex;
        }
    }

    private DispatchEvent parseEvent(String payload) {
        try {
            return objectMapper.readValue(payload, DispatchEvent.class);
        } catch (Exception ex) {
            log.warn("Failed to parse DispatchEvent payload: {}", ex.getMessage());
            return null;
        }
    }
}
