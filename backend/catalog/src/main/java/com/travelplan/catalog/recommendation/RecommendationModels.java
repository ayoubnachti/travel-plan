package com.travelplan.catalog.recommendation;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
record GraphTravelEvent(UUID eventId, UUID travelId, long version, String title, String description,
        LocalDate startDate, LocalDate endDate, Integer durationDays, int capacity, BigDecimal price, UUID managerId,
        List<GraphNamedItem> destinations, List<GraphTypedItem> activities, List<GraphTypedItem> accommodations,
        List<GraphTypedItem> transports) {
}

record GraphNamedItem(String name) {
}

record GraphTypedItem(String type, String name) {
}

@JsonIgnoreProperties(ignoreUnknown = true)
record GraphDeletedEvent(UUID eventId, UUID travelId) {
}

@JsonIgnoreProperties(ignoreUnknown = true)
record GraphUserDeletedEvent(UUID eventId, UUID userId) {
}

@JsonIgnoreProperties(ignoreUnknown = true)
record GraphBookingEvent(UUID eventId, UUID bookingId, UUID travelId, UUID userId) {
}

@JsonIgnoreProperties(ignoreUnknown = true)
record GraphFeedbackEvent(UUID eventId, UUID feedbackId, UUID travelId, UUID userId, int rating) {
}

record RecommendationDestination(String name) {
}

record RecommendationItem(String type, String name) {
}

record Recommendation(UUID id, String title, String description, LocalDate startDate, LocalDate endDate,
        Integer durationDays, int capacity, BigDecimal price, UUID managerId,
        List<RecommendationDestination> destinations, List<RecommendationItem> activities,
        List<RecommendationItem> accommodations, List<RecommendationItem> transports, List<String> reasons) {
}
