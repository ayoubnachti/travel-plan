package com.travelplan.booking.feedback;

import static com.travelplan.booking.feedback.FeedbackModels.Feedback;
import static com.travelplan.booking.feedback.FeedbackModels.FeedbackRow;
import static com.travelplan.booking.feedback.FeedbackModels.FeedbackView;
import static com.travelplan.booking.feedback.FeedbackModels.Page;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class FeedbackRepository {
    private final JdbcTemplate jdbc;

    FeedbackRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    boolean hasCompletedConfirmedTrip(UUID userId, UUID travelId) {
        return Boolean.TRUE.equals(required("""
                select exists(select 1 from bookings b join travel_copies c on c.travel_id=b.travel_id
                where b.travel_id=? and b.user_id=? and b.status='CONFIRMED'
                  and c.end_date < (now() at time zone 'UTC')::date)
                """, Boolean.class, travelId, userId));
    }

    boolean existsForUserAndTravel(UUID userId, UUID travelId) {
        return Boolean.TRUE.equals(required("select exists(select 1 from feedback where travel_id=? and user_id=?)",
                Boolean.class, travelId, userId));
    }

    Feedback insert(UUID userId, FeedbackModels.CreateFeedback request, Instant now) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into feedback(id,travel_id,user_id,rating,comment,created_at) values(?,?,?,?,?,?)", id,
                request.travelId(), userId, request.rating(), request.comment(), Timestamp.from(now));
        return new Feedback(id, request.travelId(), userId, request.rating(), request.comment(), now);
    }

    Page<FeedbackView> list(UUID travelId, UUID managerId, int page, int size) {
        FeedbackQuery query = FeedbackQuery.forFilter(travelId, managerId);
        long count = required(query.countSql(), Long.class, query.countArguments());
        int offset = Math.multiplyExact(page, size);
        var rows = jdbc.query(query.listSql(),
                (rs, row) -> new FeedbackView(rs.getObject("id", UUID.class), rs.getObject("travel_id", UUID.class),
                        rs.getObject("user_id", UUID.class), rs.getInt("rating"), rs.getString("comment"),
                        rs.getTimestamp("created_at").toInstant(), rs.getString("travel_title"), null),
                query.listArguments(size, offset));
        return new Page<>(rows, page, size, count, (int) ((count + size - 1) / size));
    }

    List<FeedbackRow> byUser(UUID userId) {
        return jdbc.query(
                "select id,travel_id,rating,comment,created_at from feedback where user_id=? order by created_at desc",
                (rs, row) -> new FeedbackRow(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getInt(3),
                        rs.getString(4), rs.getTimestamp(5).toInstant()),
                userId);
    }

    void anonymizeUser(UUID userId) {
        jdbc.update("update feedback set user_id=null where user_id=?", userId);
    }

    private <T> T required(String sql, Class<T> type, Object... args) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, type, args), "Expected a non-null database result.");
    }

    private record FeedbackQuery(String countSql, String listSql, UUID filterId, boolean filtered) {
        private static final String COLUMNS = "f.id,f.travel_id,f.user_id,f.rating,f.comment,f.created_at,c.title travel_title";
        private static final String FROM = " from feedback f left join travel_copies c on c.travel_id=f.travel_id";
        private static final String ORDER = " order by f.created_at desc limit ? offset ?";
        private static final String SELECT = "select ";

        static FeedbackQuery forFilter(UUID travelId, UUID managerId) {
            if (travelId != null) {
                return new FeedbackQuery("select count(*) from feedback f where f.travel_id=?",
                        SELECT + COLUMNS + FROM + " where f.travel_id=?" + ORDER, travelId, true);
            }
            if (managerId != null) {
                return new FeedbackQuery(
                        "select count(*) from feedback f join travel_copies c on c.travel_id=f.travel_id where c.manager_id=?",
                        SELECT + COLUMNS + FROM + " where c.manager_id=?" + ORDER, managerId, true);
            }
            return new FeedbackQuery("select count(*) from feedback f", SELECT + COLUMNS + FROM + ORDER, null, false);
        }

        Object[] listArguments(int size, int offset) {
            return filtered ? new Object[]{filterId, size, offset} : new Object[]{size, offset};
        }

        Object[] countArguments() {
            return filtered ? new Object[]{filterId} : new Object[0];
        }
    }
}
