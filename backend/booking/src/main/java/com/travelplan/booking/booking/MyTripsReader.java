package com.travelplan.booking.booking;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * My trips in one SQL query: the user's bookings with booking's copy of each
 * travel, no call to {@code travel}. Latest start date first; bookings without
 * a copy with details (phase 1 bookings before a republish) go last.
 */
@Component
class MyTripsReader {

    private static final String QUERY = """
            SELECT b.id, b.travel_id, b.user_id, b.created_at, b.status, b.amount_paid, b.paid_with, b.payment_id,
                   b.cancelled_at, c.title, c.start_date, c.end_date, c.manager_id, c.deleted_at
            FROM bookings b
            LEFT JOIN travel_copies c ON c.travel_id = b.travel_id
            WHERE b.user_id = ?
            ORDER BY (c.title IS NULL), c.start_date DESC, b.created_at DESC
            """;

    private final JdbcTemplate jdbc;

    MyTripsReader(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    List<MyTrip> forUser(UUID userId) {
        return jdbc.query(QUERY, MyTripsReader::row, userId);
    }

    private static MyTrip row(ResultSet rs, int rowNum) throws SQLException {
        String title = rs.getString("title");
        // A deleted travel's copy can have no details: then there is no travel block.
        MyTrip.Travel travel = title == null
                ? null
                : new MyTrip.Travel(title, rs.getObject("start_date", java.time.LocalDate.class),
                        rs.getObject("end_date", java.time.LocalDate.class), rs.getObject("manager_id", UUID.class));
        String paidWith = rs.getString("paid_with");
        return new MyTrip(rs.getObject("id", UUID.class), rs.getObject("travel_id", UUID.class),
                rs.getObject("user_id", UUID.class), instant(rs.getTimestamp("created_at")),
                BookingStatus.valueOf(rs.getString("status")), rs.getBigDecimal("amount_paid"),
                paidWith == null ? null : PaidWith.valueOf(paidWith), rs.getObject("payment_id", UUID.class),
                instant(rs.getTimestamp("cancelled_at")), travel, rs.getTimestamp("deleted_at") != null);
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
