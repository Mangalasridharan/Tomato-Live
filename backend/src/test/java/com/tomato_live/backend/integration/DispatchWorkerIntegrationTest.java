package com.tomato_live.backend.integration;

import com.tomato_live.backend.config.RabbitMQConfig;
import com.tomato_live.backend.dto.DispatchEvent;
import com.tomato_live.backend.models.DispatchOffer;
import com.tomato_live.backend.models.OfferStatus;
import com.tomato_live.backend.models.Order;
import com.tomato_live.backend.models.Restaurant;
import com.tomato_live.backend.models.Rider;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DispatchWorkerIntegrationTest extends AbstractDispatchIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(DispatchWorkerIntegrationTest.class);

    @Autowired private RabbitListenerEndpointRegistry listenerRegistry;
    @Autowired private RabbitTemplate rabbitTemplate;
    @Autowired private RabbitAdmin rabbitAdmin;
    @Autowired private ObjectMapper objectMapper;

    private int assertDlqExistsAndGetCount() {
        Properties dlqProps = rabbitAdmin.getQueueProperties(RabbitMQConfig.DISPATCH_DLQ);
        assertNotNull(dlqProps, "DLQ must exist in RabbitMQ before asserting message count");
        Object countObj = dlqProps.get(RabbitAdmin.QUEUE_MESSAGE_COUNT);
        assertNotNull(countObj, "DLQ QUEUE_MESSAGE_COUNT property must be present");
        return ((Number) countObj).intValue();
    }

    @Test
    void scenario1b_duplicateRabbitMqDispatchMessagesCreateSinglePendingOffer() throws Exception {
        Restaurant restaurant = createRestaurant(12.9716, 77.5946);
        Rider rider = createRider(2, true, true);
        seedRiderLocation(rider, 12.9720, 77.5950);
        Order order = createReadyOrder(restaurant, 1);

        DispatchEvent duplicateEvent = new DispatchEvent(
                DispatchEvent.TYPE_DISPATCH_ORDER, order.getId(), null, 3.0, 0, 1, Instant.now()
        );
        String payload = objectMapper.writeValueAsString(duplicateEvent);

        int duplicateCount = 10;
        for (int i = 0; i < duplicateCount; i++) {
            rabbitTemplate.convertAndSend(
                    RabbitMQConfig.DISPATCH_EXCHANGE,
                    RabbitMQConfig.ORDER_DISPATCH_ROUTING_KEY,
                    payload
            );
        }

        // Wait deterministically until the queue drains AND one pending offer exists
        Instant deadline = Instant.now().plus(Duration.ofSeconds(15));
        int remainingQueued = duplicateCount;
        long pendingCount = 0;
        while (Instant.now().isBefore(deadline)) {
            Properties qProps = rabbitAdmin.getQueueProperties(RabbitMQConfig.ORDER_DISPATCH_QUEUE);
            remainingQueued = qProps != null && qProps.get(RabbitAdmin.QUEUE_MESSAGE_COUNT) instanceof Number n
                    ? n.intValue()
                    : 0;
            pendingCount = dispatchOfferRepository.countByOrderIdAndStatus(order.getId(), OfferStatus.PENDING);
            if (remainingQueued == 0 && pendingCount >= 1) {
                break;
            }
            Thread.sleep(100);
        }
        // Small settle window for any in-flight consumer still executing
        Thread.sleep(300);

        assertEquals(0, remainingQueued, "All duplicate RabbitMQ messages must be consumed");
        assertEquals(1, dispatchOfferRepository.countByOrderIdAndStatus(order.getId(), OfferStatus.PENDING),
                "Exactly one pending offer must exist");
        assertNull(orderRepository.findById(order.getId()).orElseThrow().getAssignedRider(),
                "Offer creation must not assign a rider");
        assertEquals(0, riderRepository.findById(rider.getId()).orElseThrow().getActiveOrders(),
                "Offer creation must not consume rider capacity");
        assertEquals(1, orderRepository.findById(order.getId()).orElseThrow().getDispatchGeneration(),
                "Duplicate dispatch messages must not bump effective dispatch generation");
        assertEquals(0, assertDlqExistsAndGetCount(), "DLQ must remain empty after duplicate message delivery");

        assertAllDatabaseInvariants();
    }

    @Test
    void scenario9_parallelRabbitMqConsumersProcessOrdersWithoutDlqOrLostEvents() throws Exception {
        SimpleMessageListenerContainer dispatchContainer =
                (SimpleMessageListenerContainer) listenerRegistry.getListenerContainer("orderDispatchListener");
        SimpleMessageListenerContainer expiryContainer =
                (SimpleMessageListenerContainer) listenerRegistry.getListenerContainer("offerExpiryListener");

        assertNotNull(dispatchContainer, "orderDispatchListener must be registered");
        assertNotNull(expiryContainer, "offerExpiryListener must be registered");
        assertTrue(dispatchContainer.isRunning(), "orderDispatchListener must be running");
        assertTrue(expiryContainer.isRunning(), "offerExpiryListener must be running");
        assertTrue(dispatchContainer.getActiveConsumerCount() >= 4,
                "Expected at least 4 active dispatch consumers, got " + dispatchContainer.getActiveConsumerCount());
        assertTrue(expiryContainer.getActiveConsumerCount() >= 1,
                "Expected at least 1 active expiry consumer, got " + expiryContainer.getActiveConsumerCount());

        Restaurant restaurant = createRestaurant(12.9716, 77.5946);
        int riderCount = 10;
        for (int i = 0; i < riderCount; i++) {
            Rider rider = createRider(2, true, true);
            seedRiderLocation(rider, 12.9718 + (i * 0.0001), 77.5948 + (i * 0.0001));
        }

        int orderCount = 20;
        List<Order> orders = new ArrayList<>();
        for (int i = 0; i < orderCount; i++) {
            Order order = createReadyOrder(restaurant, 1);
            orders.add(order);
            DispatchEvent event = new DispatchEvent(
                    DispatchEvent.TYPE_DISPATCH_ORDER, order.getId(), null, 3.0, 0, 1, Instant.now()
            );
            String payload = objectMapper.writeValueAsString(event);
            rabbitTemplate.convertAndSend(
                    RabbitMQConfig.DISPATCH_EXCHANGE,
                    RabbitMQConfig.ORDER_DISPATCH_ROUTING_KEY,
                    payload
            );
        }

        // Wait deterministically (bounded polling) until all 20 orders receive a PENDING offer
        Instant deadline = Instant.now().plus(Duration.ofSeconds(25));
        long completedOffers = 0;
        while (Instant.now().isBefore(deadline)) {
            completedOffers = orders.stream()
                    .filter(o -> dispatchOfferRepository.existsByOrderIdAndStatus(o.getId(), OfferStatus.PENDING))
                    .count();
            if (completedOffers == orderCount) {
                break;
            }
            Thread.sleep(100);
        }

        assertEquals(orderCount, completedOffers, "All 20 READY orders must receive a dispatch offer");
        assertEquals(0, assertDlqExistsAndGetCount(), "DLQ must have zero messages after normal parallel dispatch");

        // Measure and log per-rider offer distribution (baseline evidence — algorithm unchanged)
        Map<UUID, Integer> offersPerRider = new HashMap<>();
        for (Order order : orders) {
            for (DispatchOffer offer : dispatchOfferRepository.findByOrderIdAndStatus(order.getId(), OfferStatus.PENDING)) {
                offersPerRider.merge(offer.getRider().getId(), 1, Integer::sum);
            }
        }
        int maxOffersToOneRider = offersPerRider.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        log.info("dispatch_distribution totalOffers={} availableRiders={} distinctRidersOffered={} maxOffersToSingleRider={}",
                completedOffers, riderCount, offersPerRider.size(), maxOffersToOneRider);
        assertEquals(riderCount, offersPerRider.size(),
                "All 10 riders (capacity 2 each) should receive offers across 20 READY orders");
        assertEquals(2, maxOffersToOneRider,
                "No rider with capacity 2 should receive more than 2 unexpired pending offers");

        assertAllDatabaseInvariants();
    }
}
