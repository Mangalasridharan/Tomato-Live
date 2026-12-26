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

    @RabbitListener(queues = RabbitMQConfig.ORDER_DISPATCH_QUEUE)
    public void onOrderDispatch(String payload) {
        DispatchEvent event = parseEvent(payload);
        if (event == null || event.orderId() == null) {
            log.warn("Ignoring malformed order dispatch message");
            return;
        }
        dispatchService.processDispatch(event);
    }

    @RabbitListener(queues = RabbitMQConfig.OFFER_EXPIRY_QUEUE)
    public void onOfferExpiry(String payload) {
        DispatchEvent event = parseEvent(payload);
        if (event == null || event.offerId() == null) {
            log.warn("Ignoring malformed offer expiry message");
            return;
        }
        dispatchService.processExpiry(event.offerId());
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
