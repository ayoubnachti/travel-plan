package com.travelplan.travel.messaging.outbox;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record TravelSavedEvent(UUID eventId, Instant occurredAt, UUID travelId, long version, String title,
        String description, LocalDate startDate, LocalDate endDate, Integer durationDays, int capacity,
        BigDecimal price, UUID managerId, List<Destination> destinations, List<NamedItem> activities,
        List<NamedItem> accommodations, List<NamedItem> transports) {

    public record Destination(String name) {
    }

    public record NamedItem(String type, String name) {
    }
}
