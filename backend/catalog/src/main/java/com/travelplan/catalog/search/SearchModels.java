package com.travelplan.catalog.search;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

record SearchTravel(UUID id, String title, String description, LocalDate startDate, LocalDate endDate,
        Integer durationDays, int capacity, BigDecimal price, UUID managerId,
        List<NamedValue> destinations, List<TypedValue> activities, List<TypedValue> accommodations,
        List<TypedValue> transports) {
    static SearchTravel from(TravelSavedEvent event) {
        return new SearchTravel(event.travelId(), event.title(), event.description(), event.startDate(),
                event.endDate(), event.durationDays(), event.capacity(), event.price(), event.managerId(),
                event.destinations() == null ? List.of() : event.destinations(),
                event.activities() == null ? List.of() : event.activities(),
                event.accommodations() == null ? List.of() : event.accommodations(),
                event.transports() == null ? List.of() : event.transports());
    }
}

record NamedValue(UUID id, String name) {}
record TypedValue(String type, String name) {}
record TravelSavedEvent(UUID eventId, UUID travelId, long version, String title, String description,
        LocalDate startDate, LocalDate endDate, Integer durationDays, int capacity, BigDecimal price,
        UUID managerId, List<NamedValue> destinations, List<TypedValue> activities,
        List<TypedValue> accommodations, List<TypedValue> transports) {}
record TravelDeletedEvent(UUID eventId, UUID travelId) {}
record SearchPage(List<SearchTravel> content, int page, int size, long totalElements, int totalPages) {}
record Suggestion(String type, String text, UUID travelId) {}
