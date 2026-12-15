package com.travelplan.travel.messaging;

import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * What travel declares in RabbitMQ (ADR-005, docs/travel-events.md).
 * <p>
 * {@code travel.events}: travel's exchange. Booking declares it too, with the
 * same arguments (topic, durable, not auto-delete, no arguments), so whichever
 * service starts first creates it. Different arguments would fail with
 * PRECONDITION_FAILED. Spring's RabbitAdmin declares it on the first
 * connection.
 * <p>
 * Publisher confirms, returns and mandatory are set in application.yml.
 */
@Configuration(proxyBeanMethods = false)
public class RabbitConfig {

    public static final String TRAVEL_EVENTS = "travel.events";

    @Bean
    TopicExchange travelEvents() {
        return new TopicExchange(TRAVEL_EVENTS, true, false);
    }
}
