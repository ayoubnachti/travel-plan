package com.travelplan.catalog.event;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

class RabbitConfigTest {

    @Test
    void declaresDurableTravelExchangesQueuesAndBindings() {
        try (var context = new AnnotationConfigApplicationContext(RabbitConfig.class)) {
            var travelExchange = context.getBean("travelEvents", TopicExchange.class);
            var deadLetterExchange = context.getBean("deadLetterExchange", DirectExchange.class);

            assertThat(travelExchange.getName()).isEqualTo("travel.events");
            assertThat(travelExchange.isDurable()).isTrue();

            assertThat(deadLetterExchange.getName()).isEqualTo("catalog.dlx");
            assertThat(deadLetterExchange.isDurable()).isTrue();

            assertQueue(context, "travelSavedQueue", "catalog.travel-saved",
                    "catalog.dlx", "catalog.travel-saved.dlq");
            assertQueue(context, "travelDeletedQueue", "catalog.travel-deleted",
                    "catalog.dlx", "catalog.travel-deleted.dlq");

            assertQueue(context, "travelSavedDeadLetterQueue",
                    "catalog.travel-saved.dlq", null, null);
            assertQueue(context, "travelDeletedDeadLetterQueue",
                    "catalog.travel-deleted.dlq", null, null);

            assertBinding(context, "travelSavedBinding",
                    "catalog.travel-saved", "travel.events", "travel.saved");
            assertBinding(context, "travelDeletedBinding",
                    "catalog.travel-deleted", "travel.events", "travel.deleted");
            assertBinding(context, "travelSavedDeadLetterBinding",
                    "catalog.travel-saved.dlq", "catalog.dlx", "catalog.travel-saved.dlq");
            assertBinding(context, "travelDeletedDeadLetterBinding",
                    "catalog.travel-deleted.dlq", "catalog.dlx", "catalog.travel-deleted.dlq");
        }
    }

    private static void assertQueue(
            AnnotationConfigApplicationContext context,
            String beanName,
            String expectedName,
            String expectedDeadLetterExchange,
            String expectedDeadLetterRoutingKey) {

        Queue queue = context.getBean(beanName, Queue.class);

        assertThat(queue.getName()).isEqualTo(expectedName);
        assertThat(queue.isDurable()).isTrue();
        assertThat(queue.isExclusive()).isFalse();
        assertThat(queue.isAutoDelete()).isFalse();

        if (expectedDeadLetterExchange == null) {
            assertThat(queue.getArguments()).doesNotContainKeys(
                    "x-dead-letter-exchange", "x-dead-letter-routing-key");
        } else {
            assertThat(queue.getArguments())
                    .containsEntry("x-dead-letter-exchange", expectedDeadLetterExchange)
                    .containsEntry("x-dead-letter-routing-key", expectedDeadLetterRoutingKey);
        }
    }

    private static void assertBinding(
            AnnotationConfigApplicationContext context,
            String beanName,
            String expectedQueue,
            String expectedExchange,
            String expectedRoutingKey) {

        Binding binding = context.getBean(beanName, Binding.class);

        assertThat(binding.getDestination()).isEqualTo(expectedQueue);
        assertThat(binding.getDestinationType()).isEqualTo(Binding.DestinationType.QUEUE);
        assertThat(binding.getExchange()).isEqualTo(expectedExchange);
        assertThat(binding.getRoutingKey()).isEqualTo(expectedRoutingKey);
    }
}
