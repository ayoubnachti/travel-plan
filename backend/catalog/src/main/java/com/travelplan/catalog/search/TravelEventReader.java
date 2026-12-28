package com.travelplan.catalog.search;

import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads {@code travel.saved} and {@code travel.deleted} (docs/contracts.md,
 * section 7) with Spring Boot's Jackson 3 {@code JsonMapper}, like booking.
 * Fields the reader does not use ({@code occurredAt}...) are ignored: see the
 * records in {@code SearchModels}.
 */
@Component
class TravelEventReader {
    private final JsonMapper json;
    private final SearchIndex index;

    TravelEventReader(JsonMapper json, SearchIndex index) {
        this.json = json;
        this.index = index;
    }

    @RabbitListener(queues = "catalog.travel-saved")
    void saved(byte[] body) {
        index.saved(json.readValue(body, TravelSavedEvent.class));
    }

    @RabbitListener(queues = "catalog.travel-deleted")
    void deleted(byte[] body) {
        index.deleted(json.readValue(body, TravelDeletedEvent.class));
    }
}
