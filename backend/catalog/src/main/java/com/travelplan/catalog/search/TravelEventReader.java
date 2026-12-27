package com.travelplan.catalog.search;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

@Component
class TravelEventReader {
    private final ObjectMapper mapper;
    private final SearchIndex index;

    TravelEventReader(ObjectMapper mapper, SearchIndex index) { this.mapper = mapper; this.index = index; }

    @RabbitListener(queues = "catalog.travel-saved")
    void saved(byte[] body) throws Exception { index.saved(mapper.readValue(body, TravelSavedEvent.class)); }

    @RabbitListener(queues = "catalog.travel-deleted")
    void deleted(byte[] body) throws Exception { index.deleted(mapper.readValue(body, TravelDeletedEvent.class)); }
}
