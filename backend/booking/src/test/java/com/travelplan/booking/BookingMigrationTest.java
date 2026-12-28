package com.travelplan.booking;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Flyway V2 on phase 1 data (TP-103): a booking made under V1 is still there
 * after V2, {@code CONFIRMED} with 0 paid. Its own empty database, so Flyway
 * can stop at V1. No Spring context.
 */
@Testcontainers
class BookingMigrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7");

    @Test
    void phaseOneBookingIsConfirmedWithNothingPaidAfterV2() throws SQLException {
        UUID travelId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        assertThat(flyway("1").migrate().migrationsExecuted).isEqualTo(1);
        try (Connection db = connect()) {
            try (PreparedStatement seats = db
                    .prepareStatement("INSERT INTO travel_seats (travel_id, booked) VALUES (?, 1)")) {
                seats.setObject(1, travelId);
                seats.executeUpdate();
            }
            try (PreparedStatement booking = db.prepareStatement(
                    "INSERT INTO bookings (id, travel_id, user_id, created_at) VALUES (?, ?, ?, now())")) {
                booking.setObject(1, bookingId);
                booking.setObject(2, travelId);
                booking.setObject(3, userId);
                booking.executeUpdate();
            }
        }

        assertThat(flyway("2").migrate().migrationsExecuted).isEqualTo(1);

        try (Connection db = connect();
                PreparedStatement query = db.prepareStatement("SELECT travel_id, user_id, status, amount_paid,"
                        + " paid_with, payment_id, cancelled_at FROM bookings WHERE id = ?")) {
            query.setObject(1, bookingId);
            try (ResultSet row = query.executeQuery()) {
                assertThat(row.next()).isTrue();
                assertThat(row.getObject("travel_id", UUID.class)).isEqualTo(travelId);
                assertThat(row.getObject("user_id", UUID.class)).isEqualTo(userId);
                assertThat(row.getString("status")).isEqualTo("CONFIRMED");
                assertThat(row.getBigDecimal("amount_paid")).isEqualByComparingTo(BigDecimal.ZERO);
                assertThat(row.getString("paid_with")).isNull();
                assertThat(row.getObject("payment_id")).isNull();
                assertThat(row.getObject("cancelled_at")).isNull();
                assertThat(row.next()).isFalse();
            }
        }
    }

    private static Flyway flyway(String target) {
        return Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration").target(target).load();
    }

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
