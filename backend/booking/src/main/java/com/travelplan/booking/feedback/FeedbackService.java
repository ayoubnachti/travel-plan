package com.travelplan.booking.feedback;

import static com.travelplan.booking.feedback.FeedbackModels.Feedback;
import static com.travelplan.booking.feedback.FeedbackModels.FeedbackView;
import static com.travelplan.booking.feedback.FeedbackModels.Page;

import com.travelplan.booking.booking.BookingBadRequestException;
import com.travelplan.booking.booking.BookingConflictException;
import com.travelplan.booking.booking.BookingForbiddenException;
import com.travelplan.booking.client.UserApi;
import com.travelplan.booking.messaging.outbox.BookingOutboxService;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class FeedbackService {
    private static final int NAMES_BATCH_SIZE = 50;
    private static final String ADMIN_ROLE = "ADMIN";

    private final FeedbackRepository feedback;
    private final UserApi users;
    private final BookingOutboxService outbox;

    FeedbackService(FeedbackRepository feedback, UserApi users, BookingOutboxService outbox) {
        this.feedback = feedback;
        this.users = users;
        this.outbox = outbox;
    }

    @Transactional
    Feedback create(UUID userId, FeedbackModels.CreateFeedback request) {
        if (!feedback.hasCompletedConfirmedTrip(userId, request.travelId())) {
            throw new BookingConflictException("Feedback is available after a confirmed trip has ended.");
        }
        if (feedback.existsForUserAndTravel(userId, request.travelId())) {
            throw new BookingConflictException("You have already rated this trip.");
        }
        Feedback saved = feedback.insert(userId, request, Instant.now());
        outbox.feedbackSaved(saved.id(), saved.travelId(), saved.userId(), saved.rating());
        return saved;
    }

    Page<FeedbackView> list(String role, UUID travelId, UUID managerId, int page, int size) {
        checkPage(page, size);
        if (travelId != null && managerId != null) {
            throw new BookingBadRequestException("Choose either travelId or managerId.");
        }
        if (travelId == null && managerId == null && !ADMIN_ROLE.equals(role)) {
            throw new BookingForbiddenException("Only an ADMIN can list all feedback.");
        }
        Page<FeedbackView> result = feedback.list(travelId, managerId, page, size);
        Map<UUID, String> names = namesFor(result.content().stream().map(FeedbackView::userId).toList());
        List<FeedbackView> content = result.content().stream().map(row -> new FeedbackView(row.id(), row.travelId(),
                row.userId(), row.rating(), row.comment(), row.createdAt(), row.travelTitle(), names.get(row.userId())))
                .toList();
        return new Page<>(content, result.page(), result.size(), result.totalElements(), result.totalPages());
    }

    private static void checkPage(int page, int size) {
        if (page < 0 || size < 1 || size > 100 || page > Integer.MAX_VALUE / size) {
            throw new BookingBadRequestException("Invalid page or size.");
        }
    }

    static Map<UUID, String> namesFor(List<UUID> ids, UserApi users) {
        List<UUID> distinct = ids.stream().filter(java.util.Objects::nonNull).distinct().toList();
        Map<UUID, String> names = new HashMap<>();
        for (int start = 0; start < distinct.size(); start += NAMES_BATCH_SIZE) {
            List<UUID> batch = distinct.subList(start, Math.min(start + NAMES_BATCH_SIZE, distinct.size()));
            users.names(batch).forEach(user -> names.put(user.id(), user.fullName()));
        }
        return names;
    }

    private Map<UUID, String> namesFor(List<UUID> ids) {
        return namesFor(ids, users);
    }
}
