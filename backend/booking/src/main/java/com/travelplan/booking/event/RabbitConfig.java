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
 * <li>{@code booking.travel-saved}: booking's queue for {@code travel.saved},
 * read by TravelSavedListener, dead-lettered the same way to
 * {@code booking.travel-saved.dlq}.</li>
 * <li>{@code user.events}: user's exchange, declared here with the same
 * arguments as in user (TP-16).</li>
 * <li>{@code booking.user-deleted}: booking's queue for {@code user.deleted},
 * dead-lettered the same way to {@code booking.user-deleted.dlq}.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
public class RabbitConfig {

    public static final String BOOKING_EVENTS = "booking.events";

    static final String TRAVEL_EVENTS = "travel.events";
    static final String TRAVEL_DELETED_KEY = "travel.deleted";
    static final String QUEUE = "booking.travel-deleted";
    static final String TRAVEL_SAVED_KEY = "travel.saved";
    static final String TRAVEL_SAVED_QUEUE = "booking.travel-saved";
    static final String TRAVEL_SAVED_DEAD_LETTER_QUEUE = "booking.travel-saved.dlq";
    static final String DEAD_LETTER_EXCHANGE = "booking.dlx";
    static final String DEAD_LETTER_QUEUE = "booking.travel-deleted.dlq";

    static final String USER_EVENTS = "user.events";
    static final String USER_DELETED_KEY = "user.deleted";
    static final String USER_DELETED_QUEUE = "booking.user-deleted";
    static final String USER_DELETED_DEAD_LETTER_QUEUE = "booking.user-deleted.dlq";

    @Bean
    TopicExchange bookingEvents() {
        return new TopicExchange(BOOKING_EVENTS, true, false);
    }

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
    Queue travelSavedQueue() {
        return QueueBuilder.durable(TRAVEL_SAVED_QUEUE).deadLetterExchange(DEAD_LETTER_EXCHANGE)
                .deadLetterRoutingKey(TRAVEL_SAVED_DEAD_LETTER_QUEUE).build();
    }

    @Bean
    Binding travelSavedBinding(Queue travelSavedQueue, TopicExchange travelEvents) {
        return BindingBuilder.bind(travelSavedQueue).to(travelEvents).with(TRAVEL_SAVED_KEY);
    }

    @Bean
    Queue travelSavedDeadLetterQueue() {
        return QueueBuilder.durable(TRAVEL_SAVED_DEAD_LETTER_QUEUE).build();
    }

    @Bean
    Binding travelSavedDeadLetterBinding(Queue travelSavedDeadLetterQueue, DirectExchange deadLetterExchange) {
        return BindingBuilder.bind(travelSavedDeadLetterQueue).to(deadLetterExchange)
                .with(TRAVEL_SAVED_DEAD_LETTER_QUEUE);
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

    // --- user.deleted (TP-16). Bean names = parameter names: there are several
    // Queue and TopicExchange beans.

    @Bean
    TopicExchange userEvents() {
        return new TopicExchange(USER_EVENTS, true, false);
    }

    @Bean
    Queue userDeletedQueue() {
        return QueueBuilder.durable(USER_DELETED_QUEUE).deadLetterExchange(DEAD_LETTER_EXCHANGE)
                .deadLetterRoutingKey(USER_DELETED_DEAD_LETTER_QUEUE).build();
    }

    @Bean
    Binding userDeletedBinding(Queue userDeletedQueue, TopicExchange userEvents) {
        return BindingBuilder.bind(userDeletedQueue).to(userEvents).with(USER_DELETED_KEY);
    }

    @Bean
    Queue userDeletedDeadLetterQueue() {
        return QueueBuilder.durable(USER_DELETED_DEAD_LETTER_QUEUE).build();
    }

    @Bean
    Binding userDeletedDeadLetterBinding(Queue userDeletedDeadLetterQueue, DirectExchange deadLetterExchange) {
        return BindingBuilder.bind(userDeletedDeadLetterQueue).to(deadLetterExchange)
                .with(USER_DELETED_DEAD_LETTER_QUEUE);
    }
}
