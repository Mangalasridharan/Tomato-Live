package com.tomato_live.backend.config;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import static org.junit.jupiter.api.Assertions.*;

class RabbitMQConfigContextTest {

    @Test
    void registersAllRequiredSpringRabbitInfrastructureBeans() {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext(RabbitMQConfig.class)) {
            CachingConnectionFactory connectionFactory = ctx.getBean(CachingConnectionFactory.class);
            RabbitTemplate template = ctx.getBean(RabbitTemplate.class);
            RabbitAdmin admin = ctx.getBean(RabbitAdmin.class);
            SimpleRabbitListenerContainerFactory listenerFactory =
                    ctx.getBean("rabbitListenerContainerFactory", SimpleRabbitListenerContainerFactory.class);

            assertNotNull(connectionFactory);
            assertTrue(connectionFactory.isPublisherConfirms());
            assertTrue(connectionFactory.isPublisherReturns());
            assertNotNull(template);
            assertNotNull(admin);
            assertNotNull(listenerFactory);
            assertTrue(ctx.containsBean("orderDispatchQueue"));
            assertTrue(ctx.containsBean("offerExpiryQueue"));
            assertTrue(ctx.containsBean("dispatchDeadLetterQueue"));
        }
    }
}
