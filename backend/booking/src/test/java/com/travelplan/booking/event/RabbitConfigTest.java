package com.travelplan.booking.event;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RabbitConfigTest {

    @Test
    void declaresTheDurableTravelSavedQueueAndBinding() {
        RabbitConfig config = new RabbitConfig();
        var queue = config.travelSavedQueue();
        var binding = config.travelSavedBinding(queue, config.travelEvents());

        assertThat(queue.getName()).isEqualTo("booking.travel-saved");
        assertThat(queue.isDurable()).isTrue();
        assertThat(binding.getDestination()).isEqualTo("booking.travel-saved");
        assertThat(binding.getRoutingKey()).isEqualTo("travel.saved");
        assertThat(binding.getExchange()).isEqualTo("travel.events");
        assertThat(queue.getArguments())
                .containsEntry("x-dead-letter-exchange", "booking.dlx")
                .containsEntry("x-dead-letter-routing-key", "booking.travel-saved.dlq");

        var deadLetterQueue = config.travelSavedDeadLetterQueue();
        var deadLetterBinding =
                config.travelSavedDeadLetterBinding(deadLetterQueue, config.deadLetterExchange());

        assertThat(deadLetterQueue.getName()).isEqualTo("booking.travel-saved.dlq");
        assertThat(deadLetterQueue.isDurable()).isTrue();
        assertThat(deadLetterBinding.getDestination()).isEqualTo("booking.travel-saved.dlq");
        assertThat(deadLetterBinding.getRoutingKey()).isEqualTo("booking.travel-saved.dlq");
        assertThat(deadLetterBinding.getExchange()).isEqualTo("booking.dlx");
    }
}
