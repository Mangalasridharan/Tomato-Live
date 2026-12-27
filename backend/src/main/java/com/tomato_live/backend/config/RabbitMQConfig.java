package com.tomato_live.backend.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.annotation.EnableRabbit;
import org.springframework.amqp.rabbit.config.RetryInterceptorBuilder;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.retry.RejectAndDontRequeueRecoverer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableRabbit
@EnableScheduling
public class RabbitMQConfig {

    public static final String DISPATCH_EXCHANGE = "tomato.dispatch.exchange";

    public static final String ORDER_DISPATCH_QUEUE = "tomato.dispatch.order";
    public static final String ORDER_DISPATCH_ROUTING_KEY = "dispatch.order";

    public static final String OFFER_EXPIRY_QUEUE = "tomato.dispatch.expiry";
    public static final String OFFER_EXPIRY_ROUTING_KEY = "dispatch.expiry";

    public static final String DISPATCH_DLQ = "tomato.dispatch.dlq";
    public static final String DISPATCH_DLQ_ROUTING_KEY = "dispatch.dlq";

    @Bean
    public CachingConnectionFactory rabbitConnectionFactory(
            @Value("${spring.rabbitmq.host:localhost}") String host,
            @Value("${spring.rabbitmq.port:5672}") int port,
            @Value("${spring.rabbitmq.username:guest}") String username,
            @Value("${spring.rabbitmq.password:guest}") String password,
            @Value("${spring.rabbitmq.virtual-host:/}") String virtualHost
    ) {
        CachingConnectionFactory factory = new CachingConnectionFactory(host, port);
        factory.setUsername(username);
        factory.setPassword(password);
        factory.setVirtualHost(virtualHost);
        factory.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.CORRELATED);
        factory.setPublisherReturns(true);
        return factory;
    }

    @Bean
    public RabbitAdmin rabbitAdmin(ConnectionFactory connectionFactory) {
        return new RabbitAdmin(connectionFactory);
    }

    @Bean
    public RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory) {
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMandatory(true);
        return template;
    }

    @Bean
    public SimpleRabbitListenerContainerFactory rabbitListenerContainerFactory(
            ConnectionFactory connectionFactory,
            @Value("${app.dispatch.prefetch:5}") int prefetch
    ) {
        if (prefetch <= 0) {
            throw new IllegalArgumentException("app.dispatch.prefetch must be positive");
        }
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setPrefetchCount(prefetch);
        // Prevent infinite immediate requeue loops; send failed messages to DLQ after bounded retries
        factory.setDefaultRequeueRejected(false);
        factory.setAdviceChain(
                RetryInterceptorBuilder.stateless()
                        .maxRetries(2)
                        .backOffOptions(500, 2.0, 5000)
                        .recoverer(new RejectAndDontRequeueRecoverer())
                        .build()
        );
        return factory;
    }

    @Bean
    public DirectExchange dispatchExchange() {
        return new DirectExchange(DISPATCH_EXCHANGE, true, false);
    }

    @Bean
    public Queue orderDispatchQueue() {
        return QueueBuilder.durable(ORDER_DISPATCH_QUEUE)
                .withArgument("x-dead-letter-exchange", DISPATCH_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", DISPATCH_DLQ_ROUTING_KEY)
                .build();
    }

    @Bean
    public Queue offerExpiryQueue() {
        return QueueBuilder.durable(OFFER_EXPIRY_QUEUE)
                .withArgument("x-dead-letter-exchange", DISPATCH_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", DISPATCH_DLQ_ROUTING_KEY)
                .build();
    }

    @Bean
    public Queue dispatchDeadLetterQueue() {
        return QueueBuilder.durable(DISPATCH_DLQ).build();
    }

    @Bean
    public Binding orderDispatchBinding(Queue orderDispatchQueue, DirectExchange dispatchExchange) {
        return BindingBuilder.bind(orderDispatchQueue).to(dispatchExchange).with(ORDER_DISPATCH_ROUTING_KEY);
    }

    @Bean
    public Binding offerExpiryBinding(Queue offerExpiryQueue, DirectExchange dispatchExchange) {
        return BindingBuilder.bind(offerExpiryQueue).to(dispatchExchange).with(OFFER_EXPIRY_ROUTING_KEY);
    }

    @Bean
    public Binding dispatchDlqBinding(Queue dispatchDeadLetterQueue, DirectExchange dispatchExchange) {
        return BindingBuilder.bind(dispatchDeadLetterQueue).to(dispatchExchange).with(DISPATCH_DLQ_ROUTING_KEY);
    }
}
