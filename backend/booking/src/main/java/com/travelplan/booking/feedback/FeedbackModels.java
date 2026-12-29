package com.travelplan.booking.feedback;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import com.fasterxml.jackson.annotation.JsonInclude;

final class FeedbackModels {
    private FeedbackModels() {
    }

    enum TargetType {
        TRAVEL, MANAGER, TRAVELER
    }
    record CreateFeedback(UUID travelId, int rating, String comment) {
    }
    record Feedback(UUID id, UUID travelId, UUID userId, int rating, String comment, Instant createdAt) {
    }
    record FeedbackView(UUID id, UUID travelId, UUID userId, int rating, String comment, Instant createdAt,
            String travelTitle, String userName) {
    }
    record CreateReport(TargetType targetType, UUID targetId, String reason) {
    }
    record Report(UUID id, UUID reporterId, TargetType targetType, UUID targetId, String reason, Instant createdAt) {
    }
    record ReportView(UUID id, UUID reporterId, TargetType targetType, UUID targetId, String reason, Instant createdAt,
            String travelTitle, String reporterName, String targetName) {
    }
    record Page<T>(List<T> content, int page, int size, long totalElements, int totalPages) {
    }
    record ManagerStats(long travelCount, long travelerCount, double averageRating, long ratingCount,
            long reportCount) {
    }
    record TravelerStats(List<Trip> pastTrips, long cancellations, List<FeedbackRow> feedback,
            @JsonInclude(JsonInclude.Include.NON_NULL) List<ReportView> reports, String preferredPaymentMethod) {
    }
    record Trip(UUID travelId, String title, String startDate, String endDate) {
    }
    record FeedbackRow(UUID id, UUID travelId, int rating, String comment, Instant createdAt) {
    }
}
