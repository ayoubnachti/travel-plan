package com.travelplan.booking.feedback;

import static com.travelplan.booking.feedback.FeedbackModels.Page;
import static com.travelplan.booking.feedback.FeedbackModels.Report;
import static com.travelplan.booking.feedback.FeedbackModels.ReportView;
import static com.travelplan.booking.feedback.FeedbackModels.TargetType;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class ReportsRepository {
    private final JdbcTemplate jdbc;

    ReportsRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    boolean exists(UUID reporterId, TargetType type, UUID targetId) {
        return Boolean.TRUE.equals(
                required("select exists(select 1 from reports where reporter_id=? and target_type=? and target_id=?)",
                        Boolean.class, reporterId, type.name(), targetId));
    }

    Report insert(UUID reporterId, FeedbackModels.CreateReport request, Instant now) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into reports(id,reporter_id,target_type,target_id,reason,created_at) values(?,?,?,?,?,?)",
                id, reporterId, request.targetType().name(), request.targetId(), request.reason(), Timestamp.from(now));
        return new Report(id, reporterId, request.targetType(), request.targetId(), request.reason(), now);
    }

    Page<ReportView> page(int page, int size) {
        long count = required("select count(*) from reports", Long.class);
        int offset = Math.multiplyExact(page, size);
        var rows = jdbc.query("""
                select r.id,r.reporter_id,r.target_type,r.target_id,r.reason,r.created_at,c.title travel_title
                from reports r left join travel_copies c on r.target_type='TRAVEL' and c.travel_id=r.target_id
                order by r.created_at desc limit ? offset ?
                """,
                (rs, row) -> new ReportView(rs.getObject("id", UUID.class), rs.getObject("reporter_id", UUID.class),
                        TargetType.valueOf(rs.getString("target_type")), rs.getObject("target_id", UUID.class),
                        rs.getString("reason"), rs.getTimestamp("created_at").toInstant(), rs.getString("travel_title"),
                        null, null),
                size, offset);
        return new Page<>(rows, page, size, count, (int) ((count + size - 1) / size));
    }

    List<ReportView> byReporter(UUID reporterId) {
        return jdbc.query("""
                select r.id,r.reporter_id,r.target_type,r.target_id,r.reason,r.created_at,c.title travel_title
                from reports r left join travel_copies c on r.target_type='TRAVEL' and c.travel_id=r.target_id
                where r.reporter_id=? order by r.created_at desc
                """,
                (rs, row) -> new ReportView(rs.getObject("id", UUID.class), rs.getObject("reporter_id", UUID.class),
                        TargetType.valueOf(rs.getString("target_type")), rs.getObject("target_id", UUID.class),
                        rs.getString("reason"), rs.getTimestamp("created_at").toInstant(), rs.getString("travel_title"),
                        null, null),
                reporterId);
    }

    long countForManager(UUID managerId) {
        return required("select count(*) from reports where target_type='MANAGER' and target_id=?", Long.class,
                managerId);
    }

    boolean travelExists(UUID travelId) {
        return Boolean.TRUE
                .equals(required("select exists(select 1 from travel_copies where travel_id=? and deleted_at is null)",
                        Boolean.class, travelId));
    }

    void anonymizeUser(UUID userId) {
        jdbc.update("update reports set reporter_id=null where reporter_id=?", userId);
    }

    private <T> T required(String sql, Class<T> type, Object... args) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, type, args), "Expected a non-null database result.");
    }
}
