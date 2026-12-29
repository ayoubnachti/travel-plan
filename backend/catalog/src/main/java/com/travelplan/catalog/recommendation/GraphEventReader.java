package com.travelplan.catalog.recommendation;

import java.util.List;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Graph consumers use queues distinct from Elasticsearch's travel queues. */
@Component
class GraphEventReader {
    private final JsonMapper json;
    private final GraphIndex graph;

    GraphEventReader(JsonMapper json, GraphIndex graph) {
        this.json = json;
        this.graph = graph;
    }

    @RabbitListener(queues = "catalog.graph-travel-saved")
    void saved(byte[] body) {
        GraphTravelEvent event = json.readValue(body, GraphTravelEvent.class);
        graph.saved(new GraphTravelEvent(event.eventId(), event.travelId(), event.version(), event.title(),
                event.description(), event.startDate(), event.endDate(), event.durationDays(), event.capacity(),
                event.price(), event.managerId(), safe(event.destinations()), safe(event.activities()),
                safe(event.accommodations()), safe(event.transports())));
    }

    @RabbitListener(queues = "catalog.graph-travel-deleted")
    void travelDeleted(byte[] body) {
        graph.deleted(json.readValue(body, GraphDeletedEvent.class));
    }

    @RabbitListener(queues = "catalog.graph-user-deleted")
    void userDeleted(byte[] body) {
        graph.userDeleted(json.readValue(body, GraphUserDeletedEvent.class));
    }

    @RabbitListener(queues = "catalog.graph-booking-confirmed")
    void confirmed(byte[] body) {
        graph.confirmed(json.readValue(body, GraphBookingEvent.class));
    }

    @RabbitListener(queues = "catalog.graph-booking-cancelled")
    void cancelled(byte[] body) {
        graph.cancelled(json.readValue(body, GraphBookingEvent.class));
    }

    @RabbitListener(queues = "catalog.graph-feedback-saved")
    void feedback(byte[] body) {
        graph.feedback(json.readValue(body, GraphFeedbackEvent.class));
    }

    private static <T> List<T> safe(List<T> list) {
        return list == null ? List.of() : list;
    }
}
