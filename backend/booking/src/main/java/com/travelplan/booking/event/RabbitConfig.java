package com.travelplan.booking.event;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * What booking declares in RabbitMQ (ADR-005). Spring declares these beans when
 * it first connects; declaring something that already exists with the same
 * arguments does nothing.
 * <ul>
 * <li>{@code travel.events}: travel's exchange. Booking declares it too, with
 * the same arguments (topic, durable), so it can bind its queue whatever
 * service starts first.</li>
 * <li>{@code booking.travel-deleted}: booking's queue for
 * {@code travel.deleted}. A message rejected after its retries goes to
 * {@code booking.dlx} → {@code booking.travel-deleted.dlq}, where it waits to
 * be looked at.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class RabbitConfig {

    static final String TRAVEL_EVENTS = "travel.events";
    static final String TRAVEL_DELETED_KEY = "travel.deleted";
    static final String QUEUE = "booking.travel-deleted";
    static final String DEAD_LETTER_EXCHANGE = "booking.dlx";
    static final String DEAD_LETTER_QUEUE = "booking.travel-deleted.dlq";

    @Bean
    TopicExchange travelEvents() {
        return new TopicExchange(TRAVEL_EVENTS, true, false);
    }

    @Bean
    Queue travelDeletedQueue() {
        return QueueBuilder.durable(QUEUE).deadLetterExchange(DEAD_LETTER_EXCHANGE)
                .deadLetterRoutingKey(DEAD_LETTER_QUEUE).build();
    }

    @Bean
    Binding travelDeletedBinding(Queue travelDeletedQueue, TopicExchange travelEvents) {
        return BindingBuilder.bind(travelDeletedQueue).to(travelEvents).with(TRAVEL_DELETED_KEY);
    }

    @Bean
    DirectExchange deadLetterExchange() {
        return new DirectExchange(DEAD_LETTER_EXCHANGE, true, false);
    }

    @Bean
    Queue travelDeletedDeadLetterQueue() {
        return QueueBuilder.durable(DEAD_LETTER_QUEUE).build();
    }

    @Bean
    Binding travelDeletedDeadLetterBinding(Queue travelDeletedDeadLetterQueue, DirectExchange deadLetterExchange) {
        return BindingBuilder.bind(travelDeletedDeadLetterQueue).to(deadLetterExchange).with(DEAD_LETTER_QUEUE);
    }
}
