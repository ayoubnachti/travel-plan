package com.travelplan.catalog.event;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RabbitMQ topology declared by the catalog reader.
 *
 * The travel exchange is declared here as well as in the travel service,
 * allowing either service to start first.
 */
@Configuration(proxyBeanMethods = false)
class RabbitConfig {

    static final String TRAVEL_EVENTS = "travel.events";

    static final String TRAVEL_SAVED_KEY = "travel.saved";
    static final String TRAVEL_SAVED_QUEUE = "catalog.travel-saved";
    static final String TRAVEL_SAVED_DEAD_LETTER_QUEUE = "catalog.travel-saved.dlq";

    static final String TRAVEL_DELETED_KEY = "travel.deleted";
    static final String TRAVEL_DELETED_QUEUE = "catalog.travel-deleted";
    static final String TRAVEL_DELETED_DEAD_LETTER_QUEUE = "catalog.travel-deleted.dlq";

    static final String DEAD_LETTER_EXCHANGE = "catalog.dlx";

    @Bean
    TopicExchange travelEvents() {
        return new TopicExchange(TRAVEL_EVENTS, true, false);
    }

    @Bean
    DirectExchange deadLetterExchange() {
        return new DirectExchange(DEAD_LETTER_EXCHANGE, true, false);
    }

    @Bean
    Queue travelSavedQueue() {
        return QueueBuilder.durable(TRAVEL_SAVED_QUEUE)
                .deadLetterExchange(DEAD_LETTER_EXCHANGE)
                .deadLetterRoutingKey(TRAVEL_SAVED_DEAD_LETTER_QUEUE)
                .build();
    }

    @Bean
    Binding travelSavedBinding(Queue travelSavedQueue, TopicExchange travelEvents) {
        return BindingBuilder.bind(travelSavedQueue)
                .to(travelEvents)
                .with(TRAVEL_SAVED_KEY);
    }

    @Bean
    Queue travelSavedDeadLetterQueue() {
        return QueueBuilder.durable(TRAVEL_SAVED_DEAD_LETTER_QUEUE).build();
    }

    @Bean
    Binding travelSavedDeadLetterBinding(
            Queue travelSavedDeadLetterQueue,
            DirectExchange deadLetterExchange) {
        return BindingBuilder.bind(travelSavedDeadLetterQueue)
                .to(deadLetterExchange)
                .with(TRAVEL_SAVED_DEAD_LETTER_QUEUE);
    }

    @Bean
    Queue travelDeletedQueue() {
        return QueueBuilder.durable(TRAVEL_DELETED_QUEUE)
                .deadLetterExchange(DEAD_LETTER_EXCHANGE)
                .deadLetterRoutingKey(TRAVEL_DELETED_DEAD_LETTER_QUEUE)
                .build();
    }

    @Bean
    Binding travelDeletedBinding(Queue travelDeletedQueue, TopicExchange travelEvents) {
        return BindingBuilder.bind(travelDeletedQueue)
                .to(travelEvents)
                .with(TRAVEL_DELETED_KEY);
    }

    @Bean
    Queue travelDeletedDeadLetterQueue() {
        return QueueBuilder.durable(TRAVEL_DELETED_DEAD_LETTER_QUEUE).build();
    }

    @Bean
    Binding travelDeletedDeadLetterBinding(
            Queue travelDeletedDeadLetterQueue,
            DirectExchange deadLetterExchange) {
        return BindingBuilder.bind(travelDeletedDeadLetterQueue)
                .to(deadLetterExchange)
                .with(TRAVEL_DELETED_DEAD_LETTER_QUEUE);
    }
}
