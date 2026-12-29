package com.travelplan.booking.feedback;

import com.travelplan.booking.booking.BookingConflictException;
import com.travelplan.booking.booking.BookingForbiddenException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
class FeedbackController {
    private static final String ADMIN_ROLE = "ADMIN";

    private final JdbcTemplate jdbc;
    FeedbackController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    record CreateFeedback(@NotNull UUID travelId, @Min(1) @Max(5) int rating, @Size(max = 2000) String comment) {
    }
    record Feedback(UUID id, UUID travelId, UUID userId, int rating, String comment, Instant createdAt) {
    }
    record Page<T>(java.util.List<T> content, int page, int size, long totalElements, int totalPages) {
    }

    @PostMapping("/api/feedback")
    @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    Feedback create(@AuthenticationPrincipal Jwt token, @Valid @RequestBody CreateFeedback request) {
        UUID userId = UUID.fromString(token.getSubject());
        Boolean eligible = requiredQueryForObject(
                """
                        select exists(select 1 from bookings b join travel_copies c on c.travel_id=b.travel_id
                        where b.travel_id=? and b.user_id=? and b.status='CONFIRMED' and c.end_date < (now() at time zone 'UTC')::date)
                        """,
                Boolean.class, request.travelId(), userId);
        if (!Boolean.TRUE.equals(eligible))
            throw new BookingConflictException("Feedback is available after a confirmed trip has ended.");
        if (Boolean.TRUE
                .equals(requiredQueryForObject("select exists(select 1 from feedback where travel_id=? and user_id=?)",
                        Boolean.class, request.travelId(), userId)))
            throw new BookingConflictException("You have already rated this trip.");
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.update("insert into feedback(id,travel_id,user_id,rating,comment,created_at) values(?,?,?,?,?,?)", id,
                request.travelId(), userId, request.rating(), request.comment(), now);
        return new Feedback(id, request.travelId(), userId, request.rating(), request.comment(), now);
    }

    @GetMapping("/api/feedback")
    Page<Feedback> list(@AuthenticationPrincipal Jwt token, @RequestParam(required = false) UUID travelId,
            @RequestParam(required = false) UUID managerId, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        if (page < 0 || size < 1 || size > 100 || (travelId != null && managerId != null))
            throw new IllegalArgumentException("Invalid page or filter.");
        FeedbackFilter filter = FeedbackFilter.from(travelId, managerId);
        Object[] args = filter.arguments(travelId, managerId);
        if (filter == FeedbackFilter.NONE && !ADMIN_ROLE.equals(token.getClaimAsString("role")))
            throw new BookingForbiddenException("Only an ADMIN can list all feedback.");
        long total = requiredQueryForObject(filter.countSql(), Long.class, args);
        Object[] rowArgs = java.util.Arrays.copyOf(args, args.length + 2);
        rowArgs[args.length] = size;
        rowArgs[args.length + 1] = page * size;
        var rows = jdbc.query(filter.listSql(),
                (rs, n) -> new Feedback(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        rs.getObject(3, UUID.class), rs.getInt(4), rs.getString(5), rs.getTimestamp(6).toInstant()),
                rowArgs);
        return new Page<>(rows, page, size, total, (int) ((total + size - 1) / size));
    }

    private <T> T requiredQueryForObject(String sql, Class<T> type, Object... args) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, type, args), "Expected a non-null database result.");
    }

    private enum FeedbackFilter {
        // Each complete SQL statement is a constant; IDs and pagination remain JDBC
        // parameters.
        NONE("select count(*) from feedback f",
                "select f.id,f.travel_id,f.user_id,f.rating,f.comment,f.created_at from feedback f order by f.created_at desc limit ? offset ?"), TRAVEL(
                        "select count(*) from feedback f where f.travel_id=?",
                        "select f.id,f.travel_id,f.user_id,f.rating,f.comment,f.created_at from feedback f where f.travel_id=? order by f.created_at desc limit ? offset ?"), MANAGER(
                                "select count(*) from feedback f join travel_copies c on c.travel_id=f.travel_id where c.manager_id=?",
                                "select f.id,f.travel_id,f.user_id,f.rating,f.comment,f.created_at from feedback f join travel_copies c on c.travel_id=f.travel_id where c.manager_id=? order by f.created_at desc limit ? offset ?");

        private final String countSql;
        private final String listSql;

        FeedbackFilter(String countSql, String listSql) {
            this.countSql = countSql;
            this.listSql = listSql;
        }

        String countSql() {
            return countSql;
        }

        String listSql() {
            return listSql;
        }

        Object[] arguments(UUID travelId, UUID managerId) {
            return switch (this) {
                case TRAVEL -> new Object[]{travelId};
                case MANAGER -> new Object[]{managerId};
                case NONE -> new Object[0];
            };
        }

        static FeedbackFilter from(UUID travelId, UUID managerId) {
            if (travelId != null) {
                return TRAVEL;
            }
            if (managerId != null) {
                return MANAGER;
            }
            return NONE;
        }
    }
}
