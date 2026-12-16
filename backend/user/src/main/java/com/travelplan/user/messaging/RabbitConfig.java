package com.travelplan.user.messaging;

import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * What user declares in RabbitMQ (ADR-005, docs/user-events.md).
 * <p>
 * {@code user.events}: user's exchange. Booking declares it too, with the same
 * arguments (topic, durable, not auto-delete, no arguments), so whichever
 * service starts first creates it. Different arguments would fail with
 * PRECONDITION_FAILED. Spring's RabbitAdmin declares it on the first
 * connection.
 * <p>
 * Publisher confirms, returns and mandatory are set in application.yml.
 */
@Configuration(proxyBeanMethods = false)
public class RabbitConfig {

    public static final String USER_EVENTS = "user.events";

    @Bean
    TopicExchange userEvents() {
        return new TopicExchange(USER_EVENTS, true, false);
    }
}
