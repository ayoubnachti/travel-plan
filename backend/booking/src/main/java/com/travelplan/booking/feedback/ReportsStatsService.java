package com.travelplan.booking.feedback;

import static com.travelplan.booking.feedback.FeedbackModels.CreateReport;
import static com.travelplan.booking.feedback.FeedbackModels.ManagerStats;
import static com.travelplan.booking.feedback.FeedbackModels.Page;
import static com.travelplan.booking.feedback.FeedbackModels.Report;
import static com.travelplan.booking.feedback.FeedbackModels.ReportView;
import static com.travelplan.booking.feedback.FeedbackModels.TargetType;
import static com.travelplan.booking.feedback.FeedbackModels.TravelerStats;

import com.travelplan.booking.booking.BookingBadRequestException;
import com.travelplan.booking.booking.BookingConflictException;
import com.travelplan.booking.booking.BookingForbiddenException;
import com.travelplan.booking.booking.Caller;
import com.travelplan.booking.client.RemoteNotFoundException;
import com.travelplan.booking.client.UserApi;
import com.travelplan.booking.client.UserApi.UserName;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
class ReportsStatsService {
    private final ReportsRepository reports;
    private final FeedbackRepository feedback;
    private final TravelerStatsRepository stats;
    private final UserApi users;

    ReportsStatsService(ReportsRepository reports, FeedbackRepository feedback, TravelerStatsRepository stats,
            UserApi users) {
        this.reports = reports;
        this.feedback = feedback;
        this.stats = stats;
        this.users = users;
    }

    Report report(UUID reporterId, CreateReport request) {
        if (reporterId.equals(request.targetId())) {
            throw new BookingBadRequestException("You cannot report yourself.");
        }
        validateTarget(request.targetType(), request.targetId());
        if (reports.exists(reporterId, request.targetType(), request.targetId())) {
            throw new BookingConflictException("You have already reported this target.");
        }
        return reports.insert(reporterId, request, Instant.now());
    }

    Page<ReportView> reports(int page, int size) {
        checkPage(page, size);
        Page<ReportView> result = reports.page(page, size);
        return enrich(result);
    }

    ManagerStats manager(UUID id) {
        return new ManagerStats(stats.managerTravelCount(id), stats.managerTravelerCount(id), stats.averageRating(id),
                stats.ratingCount(id), reports.countForManager(id));
    }

    TravelerStats traveler(Caller caller, UUID id) {
        if (!canViewTraveler(caller, id)) {
            throw new BookingForbiddenException("You cannot view this traveler profile.");
        }
        List<ReportView> reportHistory = null;
        if (caller.isAdmin() || caller.id().equals(id)) {
            reportHistory = enrich(reports.byReporter(id));
        }
        return new TravelerStats(stats.pastTrips(id), stats.cancellations(id), feedback.byUser(id), reportHistory,
                stats.preferredPaymentMethod(id));
    }

    private void validateTarget(TargetType type, UUID targetId) {
        if (type == TargetType.TRAVEL) {
            if (!reports.travelExists(targetId)) {
                throw new RemoteNotFoundException("travel", targetId.toString());
            }
            return;
        }
        UserName target = users.names(List.of(targetId)).stream().filter(user -> targetId.equals(user.id())).findFirst()
                .orElseThrow(() -> new RemoteNotFoundException("user", targetId.toString()));
        String requiredRole = type == TargetType.MANAGER ? "TRAVEL_MANAGER" : "TRAVELER";
        if (!requiredRole.equals(target.role())) {
            throw new BookingConflictException("Report target must have role " + requiredRole + ".");
        }
    }

    private boolean canViewTraveler(Caller caller, UUID travelerId) {
        if (caller.isAdmin() || caller.id().equals(travelerId)) {
            return true;
        }
        return !caller.isTravelerOnly() && stats.managerHasTraveler(travelerId, caller.id());
    }

    private Page<ReportView> enrich(Page<ReportView> page) {
        List<ReportView> content = enrich(page.content());
        return new Page<>(content, page.page(), page.size(), page.totalElements(), page.totalPages());
    }

    private List<ReportView> enrich(List<ReportView> rows) {
        List<UUID> userIds = new ArrayList<>();
        for (ReportView row : rows) {
            userIds.add(row.reporterId());
            if (row.targetType() != TargetType.TRAVEL) {
                userIds.add(row.targetId());
            }
        }
        Map<UUID, String> names = FeedbackService.namesFor(userIds, users);
        return rows.stream().map(row -> {
            String targetName = row.targetType() == TargetType.TRAVEL
                    ? row.travelTitle()
                    : names.getOrDefault(row.targetId(), "Deleted user");
            return new ReportView(row.id(), row.reporterId(), row.targetType(), row.targetId(), row.reason(),
                    row.createdAt(), row.travelTitle(),
                    row.reporterId() == null ? null : names.getOrDefault(row.reporterId(), "Deleted user"), targetName);
        }).toList();
    }

    private static void checkPage(int page, int size) {
        if (page < 0 || size < 1 || size > 100 || page > Integer.MAX_VALUE / size) {
            throw new BookingBadRequestException("Invalid page or size.");
        }
    }
}
