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

    private static final String GRAPH_PREFIX = "catalog.graph-";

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
    Queue travelDeletedQueue() {
        return QueueBuilder.durable(TRAVEL_DELETED_QUEUE).deadLetterExchange(DEAD_LETTER_EXCHANGE)
                .deadLetterRoutingKey(TRAVEL_DELETED_DEAD_LETTER_QUEUE).build();
    }

    @Bean
    Binding travelDeletedBinding(Queue travelDeletedQueue, TopicExchange travelEvents) {
        return BindingBuilder.bind(travelDeletedQueue).to(travelEvents).with(TRAVEL_DELETED_KEY);
    }

    @Bean
    Queue travelDeletedDeadLetterQueue() {
        return QueueBuilder.durable(TRAVEL_DELETED_DEAD_LETTER_QUEUE).build();
    }

    @Bean
    Binding travelDeletedDeadLetterBinding(Queue travelDeletedDeadLetterQueue, DirectExchange deadLetterExchange) {
        return BindingBuilder.bind(travelDeletedDeadLetterQueue).to(deadLetterExchange)
                .with(TRAVEL_DELETED_DEAD_LETTER_QUEUE);
    }

    @Bean
    TopicExchange userEvents() {
        TopicExchange exchange = new TopicExchange("user.events", true, false);
        exchange.setShouldDeclare(false);
        return exchange;
    }

    @Bean
    TopicExchange bookingEvents() {
        TopicExchange exchange = new TopicExchange("booking.events", true, false);
        exchange.setShouldDeclare(false);
        return exchange;
    }

    @Bean
    Queue graphTravelSavedQueue() {
        return graphQueue("travel-saved");
    }

    @Bean
    Binding graphTravelSavedBinding(Queue graphTravelSavedQueue, TopicExchange travelEvents) {
        return BindingBuilder.bind(graphTravelSavedQueue).to(travelEvents).with(TRAVEL_SAVED_KEY);
    }

    @Bean
    Queue graphTravelDeletedQueue() {
        return graphQueue("travel-deleted");
    }

    @Bean
    Binding graphTravelDeletedBinding(Queue graphTravelDeletedQueue, TopicExchange travelEvents) {
        return BindingBuilder.bind(graphTravelDeletedQueue).to(travelEvents).with(TRAVEL_DELETED_KEY);
    }

    @Bean
    Queue graphUserDeletedQueue() {
        return graphQueue("user-deleted");
    }

    @Bean
    Binding graphUserDeletedBinding(Queue graphUserDeletedQueue, TopicExchange userEvents) {
        return BindingBuilder.bind(graphUserDeletedQueue).to(userEvents).with("user.deleted");
    }

    @Bean
    Queue graphBookingConfirmedQueue() {
        return graphQueue("booking-confirmed");
    }

    @Bean
    Binding graphBookingConfirmedBinding(Queue graphBookingConfirmedQueue, TopicExchange bookingEvents) {
        return BindingBuilder.bind(graphBookingConfirmedQueue).to(bookingEvents).with("booking.confirmed");
    }

    @Bean
    Queue graphBookingCancelledQueue() {
        return graphQueue("booking-cancelled");
    }

    @Bean
    Binding graphBookingCancelledBinding(Queue graphBookingCancelledQueue, TopicExchange bookingEvents) {
        return BindingBuilder.bind(graphBookingCancelledQueue).to(bookingEvents).with("booking.cancelled");
    }

    @Bean
    Queue graphFeedbackSavedQueue() {
        return graphQueue("feedback-saved");
    }

    @Bean
    Binding graphFeedbackSavedBinding(Queue graphFeedbackSavedQueue, TopicExchange bookingEvents) {
        return BindingBuilder.bind(graphFeedbackSavedQueue).to(bookingEvents).with("feedback.saved");
    }

    @Bean
    Queue graphTravelSavedDeadLetterQueue() {
        return graphDeadLetterQueue("travel-saved");
    }

    @Bean
    Binding graphTravelSavedDeadLetterBinding(Queue graphTravelSavedDeadLetterQueue,
            DirectExchange deadLetterExchange) {
        return graphDeadLetterBinding(graphTravelSavedDeadLetterQueue, deadLetterExchange, "travel-saved");
    }

    @Bean
    Queue graphTravelDeletedDeadLetterQueue() {
        return graphDeadLetterQueue("travel-deleted");
    }

    @Bean
    Binding graphTravelDeletedDeadLetterBinding(Queue graphTravelDeletedDeadLetterQueue,
            DirectExchange deadLetterExchange) {
        return graphDeadLetterBinding(graphTravelDeletedDeadLetterQueue, deadLetterExchange, "travel-deleted");
    }

    @Bean
    Queue graphUserDeletedDeadLetterQueue() {
        return graphDeadLetterQueue("user-deleted");
    }

    @Bean
    Binding graphUserDeletedDeadLetterBinding(Queue graphUserDeletedDeadLetterQueue,
            DirectExchange deadLetterExchange) {
        return graphDeadLetterBinding(graphUserDeletedDeadLetterQueue, deadLetterExchange, "user-deleted");
    }

    @Bean
    Queue graphBookingConfirmedDeadLetterQueue() {
        return graphDeadLetterQueue("booking-confirmed");
    }

    @Bean
    Binding graphBookingConfirmedDeadLetterBinding(Queue graphBookingConfirmedDeadLetterQueue,
            DirectExchange deadLetterExchange) {
        return graphDeadLetterBinding(graphBookingConfirmedDeadLetterQueue, deadLetterExchange, "booking-confirmed");
    }

    @Bean
    Queue graphBookingCancelledDeadLetterQueue() {
        return graphDeadLetterQueue("booking-cancelled");
    }

    @Bean
    Binding graphBookingCancelledDeadLetterBinding(Queue graphBookingCancelledDeadLetterQueue,
            DirectExchange deadLetterExchange) {
        return graphDeadLetterBinding(graphBookingCancelledDeadLetterQueue, deadLetterExchange, "booking-cancelled");
    }

    @Bean
    Queue graphFeedbackSavedDeadLetterQueue() {
        return graphDeadLetterQueue("feedback-saved");
    }

    @Bean
    Binding graphFeedbackSavedDeadLetterBinding(Queue graphFeedbackSavedDeadLetterQueue,
            DirectExchange deadLetterExchange) {
        return graphDeadLetterBinding(graphFeedbackSavedDeadLetterQueue, deadLetterExchange, "feedback-saved");
    }

    private static Queue graphQueue(String event) {
        String name = GRAPH_PREFIX + event;
        return QueueBuilder.durable(name).deadLetterExchange(DEAD_LETTER_EXCHANGE).deadLetterRoutingKey(name + ".dlq")
                .build();
    }

    private static Queue graphDeadLetterQueue(String event) {
        return QueueBuilder.durable(GRAPH_PREFIX + event + ".dlq").build();
    }

    private static Binding graphDeadLetterBinding(Queue queue, DirectExchange exchange, String event) {
        return BindingBuilder.bind(queue).to(exchange).with(GRAPH_PREFIX + event + ".dlq");
    }
}
