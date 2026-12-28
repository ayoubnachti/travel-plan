package com.travelplan.booking.feedback;

import com.travelplan.booking.booking.Caller;
import com.travelplan.booking.booking.BookingForbiddenException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
class ReportsStatsController {
    private final JdbcTemplate jdbc;
    ReportsStatsController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    enum TargetType {
        TRAVEL, MANAGER, TRAVELER
    }
    record CreateReport(@NotNull TargetType targetType, @NotNull UUID targetId,
            @NotBlank @Size(max = 2000) String reason) {
    }
    record Report(UUID id, UUID reporterId, TargetType targetType, UUID targetId, String reason, Instant createdAt) {
    }
    record Page<T>(List<T> content, int page, int size, long totalElements, int totalPages) {
    }

    @PostMapping("/api/reports")
    @ResponseStatus(HttpStatus.CREATED)
    Report report(@AuthenticationPrincipal Jwt token, @Valid @RequestBody CreateReport request) {
        UUID reporter = UUID.fromString(token.getSubject());
        if (reporter.equals(request.targetId()))
            throw new IllegalArgumentException("You cannot report yourself.");
        if (Boolean.TRUE.equals(requiredQueryForObject(
                "select exists(select 1 from reports where reporter_id=? and target_type=? and target_id=?)",
                Boolean.class, reporter, request.targetType().name(), request.targetId())))
            throw new com.travelplan.booking.booking.BookingConflictException("You have already reported this target.");
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.update("insert into reports(id,reporter_id,target_type,target_id,reason,created_at) values(?,?,?,?,?,?)",
                id, reporter, request.targetType().name(), request.targetId(), request.reason(), now);
        return new Report(id, reporter, request.targetType(), request.targetId(), request.reason(), now);
    }

    @GetMapping("/api/reports")
    Page<Report> reports(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        checkPage(page, size);
        long total = requiredQueryForObject("select count(*) from reports", Long.class);
        var rows = jdbc.query(
                "select id,reporter_id,target_type,target_id,reason,created_at from reports order by created_at desc limit ? offset ?",
                (rs, n) -> new Report(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        TargetType.valueOf(rs.getString(3)), rs.getObject(4, UUID.class), rs.getString(5),
                        rs.getTimestamp(6).toInstant()),
                size, page * size);
        return new Page<>(rows, page, size, total, (int) ((total + size - 1) / size));
    }

    record ManagerStats(long travelCount, long travelerCount, double averageRating, long ratingCount,
            long reportCount) {
    }
    @GetMapping("/api/stats/managers/{id}")
    ManagerStats manager(@PathVariable UUID id) {
        long travels = requiredQueryForObject(
                "select count(*) from travel_copies where manager_id=? and deleted_at is null", Long.class, id);
        long travelers = requiredQueryForObject(
                "select count(distinct b.user_id) from bookings b join travel_copies c on c.travel_id=b.travel_id where c.manager_id=? and b.user_id is not null",
                Long.class, id);
        Map<String, Object> rating = jdbc.queryForMap(
                "select coalesce(avg(f.rating),0) average,count(f.id) amount from feedback f join travel_copies c on c.travel_id=f.travel_id where c.manager_id=?",
                id);
        long reports = requiredQueryForObject(
                "select count(*) from reports where target_type='MANAGER' and target_id=?", Long.class, id);
        double averageRating = requiredNumber(rating, "average").doubleValue();
        long ratingCount = requiredNumber(rating, "amount").longValue();
        return new ManagerStats(travels, travelers, averageRating, ratingCount, reports);
    }

    record TravelerStats(List<Trip> pastTrips, long cancellations, List<FeedbackRow> feedback, List<Report> reports,
            String preferredPaymentMethod) {
    }
    record Trip(UUID travelId, String title, String startDate, String endDate) {
    }
    record FeedbackRow(UUID id, UUID travelId, int rating, String comment, Instant createdAt) {
    }
    @GetMapping("/api/stats/travelers/{id}")
    TravelerStats traveler(@AuthenticationPrincipal Jwt token, @PathVariable UUID id) {
        Caller caller = Caller.of(token);
        if (!canViewTraveler(caller, id)) {
            throw new BookingForbiddenException("You cannot view this traveler profile.");
        }
        var past = jdbc.query(
                "select b.travel_id,c.title,c.start_date,c.end_date from bookings b join travel_copies c on c.travel_id=b.travel_id where b.user_id=? and b.status='CONFIRMED' and c.end_date < (now() at time zone 'UTC')::date order by c.end_date desc",
                (rs, n) -> new Trip(rs.getObject(1, UUID.class), rs.getString(2), rs.getDate(3).toString(),
                        rs.getDate(4).toString()),
                id);
        long cancellations = requiredQueryForObject(
                "select count(*) from bookings where user_id=? and status='CANCELLED'", Long.class, id);
        var feedback = jdbc.query(
                "select id,travel_id,rating,comment,created_at from feedback where user_id=? order by created_at desc",
                (rs, n) -> new FeedbackRow(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getInt(3),
                        rs.getString(4), rs.getTimestamp(5).toInstant()),
                id);
        var reports = jdbc.query(
                "select id,reporter_id,target_type,target_id,reason,created_at from reports where reporter_id=? order by created_at desc",
                (rs, n) -> new Report(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        TargetType.valueOf(rs.getString(3)), rs.getObject(4, UUID.class), rs.getString(5),
                        rs.getTimestamp(6).toInstant()),
                id);
        String method = jdbc.query(
                "select paid_with from bookings where user_id=? and paid_with is not null group by paid_with order by count(*) desc limit 1",
                rs -> rs.next() ? rs.getString(1) : null, id);
        return new TravelerStats(past, cancellations, feedback, reports, method);
    }
    private static void checkPage(int page, int size) {
        if (page < 0 || size < 1 || size > 100 || page > Integer.MAX_VALUE / size)
            throw new IllegalArgumentException("Invalid page or size.");
    }

    private boolean canViewTraveler(Caller caller, UUID travelerId) {
        if (caller.isAdmin() || caller.id().equals(travelerId)) {
            return true;
        }
        if (caller.isTravelerOnly()) {
            return false;
        }
        return Boolean.TRUE.equals(requiredQueryForObject(
                "select exists(select 1 from bookings b join travel_copies c on c.travel_id=b.travel_id where b.user_id=? and c.manager_id=?)",
                Boolean.class, travelerId, caller.id()));
    }

    private <T> T requiredQueryForObject(String sql, Class<T> type, Object... args) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, type, args), "Expected a non-null database result.");
    }

    private static Number requiredNumber(Map<String, Object> row, String column) {
        Object value = row.get(column);
        if (value instanceof Number number) {
            return number;
        }
        throw new IllegalStateException("Database returned no numeric value for " + column + ".");
    }
}
