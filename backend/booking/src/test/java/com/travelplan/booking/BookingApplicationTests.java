package com.travelplan.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.travelplan.booking.booking.Booking;
import com.travelplan.booking.booking.BookingRepository;
import com.travelplan.booking.booking.TravelSeats;
import com.travelplan.booking.booking.TravelSeatsRepository;
import com.travelplan.booking.event.TravelDeletedListener;
import com.travelplan.booking.event.UserDeletedListener;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Full context against a real PostgreSQL (same image as Compose): Flyway runs
 * and Hibernate validates the schema. Vault is off; the container's login
 * replaces the Vault one through {@code @ServiceConnection}.
 */
@SpringBootTest(properties = { "eureka.client.register-with-eureka=false", "eureka.client.fetch-registry=false",
                "spring.cloud.vault.enabled=false", "spring.config.on-not-found=ignore",
                "travelplan.outbox.relay.enabled=false",
                // No RabbitMQ in these tests: the consumer is called directly.
                "spring.rabbitmq.listener.simple.auto-startup=false" })
@Testcontainers
class BookingApplicationTests {

        @Container
        @ServiceConnection
        static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7");

        @Autowired
        private JdbcTemplate jdbc;

        @Autowired
        private TravelSeatsRepository seats;

        @Autowired
        private BookingRepository bookings;

        @Test
        void flywayCreatesTheBookingFeedbackReportsAndOutboxTables() {
                assertThat(jdbc.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE success",
                                Integer.class))
                                .isEqualTo(5);
                assertThat(jdbc.queryForObject(
                                "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public'"
                                                + " AND table_name IN ('travel_seats', 'bookings', 'processed_events', 'travel_copies',"
                                                + " 'feedback', 'reports', 'outbox_events')",
                                Integer.class)).isEqualTo(7);
                // V4 (TP-105): the price to capture, nullable.
                assertThat(jdbc.queryForMap("SELECT data_type, is_nullable, numeric_precision, numeric_scale"
                                + " FROM information_schema.columns WHERE table_name = 'bookings' AND column_name = 'amount_due'"))
                                .containsEntry("data_type", "numeric").containsEntry("is_nullable", "YES")
                                .containsEntry("numeric_precision", 8).containsEntry("numeric_scale", 2);
        }

        // Database rules of Flyway V2 (TP-103), checked on the real PostgreSQL.

        @Test
        void secondActiveBookingForTheSameUserAndTravelIsRefused() {
                UUID travelId = seatsRow();
                UUID user = UUID.randomUUID();
                insertBooking(travelId, user, "CONFIRMED", null);

                assertThatThrownBy(() -> insertBooking(travelId, user, "PENDING", null))
                                .isInstanceOf(DuplicateKeyException.class);
        }

        @Test
        void newBookingIsAcceptedOnceTheFirstIsCancelled() {
                UUID travelId = seatsRow();
                UUID user = UUID.randomUUID();
                insertBooking(travelId, user, "CANCELLED", Instant.now());

                insertBooking(travelId, user, "CONFIRMED", null);

                assertThat(countBookings(travelId)).isEqualTo(2);
        }

        @Test
        void twoBookingsWithADeletedUserOnTheSameTravelAreAccepted() {
                UUID travelId = seatsRow();

                insertBooking(travelId, null, "CONFIRMED", null);
                insertBooking(travelId, null, "CONFIRMED", null);

                assertThat(countBookings(travelId)).isEqualTo(2);
        }

        @Test
        void cancelledWithoutCancelledAtIsRefused() {
                UUID travelId = seatsRow();
                UUID user = UUID.randomUUID();

                assertThatThrownBy(() -> insertBooking(travelId, user, "CANCELLED", null))
                                .isInstanceOf(DataIntegrityViolationException.class)
                                .hasMessageContaining("bookings_cancelled_at_check");
        }

        @Test
        void samePaymentIdTwiceIsRefused() {
                UUID travelId = seatsRow();
                UUID payment = UUID.randomUUID();
                String sql = "INSERT INTO bookings (id, travel_id, user_id, created_at, payment_id) VALUES (?, ?, ?, now(), ?)";
                jdbc.update(sql, UUID.randomUUID(), travelId, UUID.randomUUID(), payment);
                UUID secondId = UUID.randomUUID();
                UUID secondUser = UUID.randomUUID();

                assertThatThrownBy(() -> jdbc.update(sql, secondId, travelId, secondUser, payment))
                                .isInstanceOf(DuplicateKeyException.class)
                                .hasMessageContaining("bookings_payment_id_key");
        }

        @Test
        void deletingASeatsRowThatHasBookingsIsRefused() {
                UUID travelId = UUID.randomUUID();
                seats.saveAndFlush(new TravelSeats(travelId));
                bookings.saveAndFlush(new Booking(travelId, UUID.randomUUID()));

                assertThatThrownBy(() -> jdbc.update("DELETE FROM travel_seats WHERE travel_id = ?", travelId))
                                .isInstanceOf(DataIntegrityViolationException.class)
                                .hasMessageContaining("bookings_travel_id_fkey");
                assertThat(countBookings(travelId)).isEqualTo(1);
        }

        @Test
        void travelCopyWithMissingDetailsIsRefusedUnlessDeleted() {
                UUID incomplete = UUID.randomUUID();
                UUID incompleteManager = UUID.randomUUID();
                // The insert leaves out the capacity.
                String withoutCapacity = "INSERT INTO travel_copies (travel_id, version, title, start_date, end_date,"
                                + " price, manager_id) VALUES (?, 1, 'Desert week', DATE '2027-01-10', DATE '2027-01-16', 499.00, ?)";
                assertThatThrownBy(() -> jdbc.update(withoutCapacity, incomplete, incompleteManager))
                                .isInstanceOf(DataIntegrityViolationException.class)
                                .hasMessageContaining("travel_copies_complete_check");

                UUID complete = UUID.randomUUID();
                jdbc.update("INSERT INTO travel_copies (travel_id, version, title, start_date, end_date, price, capacity,"
                                + " manager_id) VALUES (?, 1, 'Desert week', DATE '2027-01-10', DATE '2027-01-16', 499.00, 12, ?)",
                                complete, UUID.randomUUID());
                UUID deleted = UUID.randomUUID();
                jdbc.update("INSERT INTO travel_copies (travel_id, deleted_at) VALUES (?, now())", deleted);

                assertThat(jdbc.queryForObject("SELECT count(*) FROM travel_copies WHERE travel_id IN (?, ?)",
                                Integer.class,
                                complete, deleted)).isEqualTo(2);
        }

        private UUID seatsRow() {
                UUID travelId = UUID.randomUUID();
                jdbc.update("INSERT INTO travel_seats (travel_id, booked) VALUES (?, 0)", travelId);
                return travelId;
        }

        private void insertBooking(UUID travelId, UUID userId, String status, Instant cancelledAt) {
                jdbc.update(
                                "INSERT INTO bookings (id, travel_id, user_id, created_at, status, cancelled_at)"
                                                + " VALUES (?, ?, ?, now(), ?, ?)",
                                UUID.randomUUID(), travelId, userId, status,
                                cancelledAt == null ? null : Timestamp.from(cancelledAt));
        }

        private int countBookings(UUID travelId) {
                return jdbc.queryForObject("SELECT count(*) FROM bookings WHERE travel_id = ?", Integer.class,
                                travelId);
        }

        @Autowired
        private TravelDeletedListener travelDeleted;

        @Test
        void sameTravelDeletedEventTwiceCancelsTheBookingsOnceAndKeepsThem() {
                UUID travelId = UUID.randomUUID();
                jdbc.update("INSERT INTO travel_seats (travel_id, booked) VALUES (?, 1)", travelId);
                bookings.saveAndFlush(new Booking(travelId, UUID.randomUUID()));
                UUID eventId = UUID.randomUUID();
                String body = "{\"eventId\":\"" + eventId + "\",\"travelId\":\"" + travelId + "\"}";
                Message event = new Message(body.getBytes(StandardCharsets.UTF_8), new MessageProperties());

                travelDeleted.onTravelDeleted(event);
                travelDeleted.onTravelDeleted(event);

                // TP-103 step 3: nothing is deleted. The booking stays, cancelled; the place is
                // free.
                assertThat(jdbc.queryForList("SELECT status FROM bookings WHERE travel_id = ?", String.class, travelId))
                                .containsExactly("CANCELLED");
                assertThat(jdbc.queryForObject("SELECT booked FROM travel_seats WHERE travel_id = ?", Integer.class,
                                travelId))
                                .isZero();
                assertThat(jdbc.queryForObject("SELECT deleted_at IS NOT NULL FROM travel_copies WHERE travel_id = ?",
                                Boolean.class, travelId)).isTrue();
                // By event id: the tests share one database (TP-16 adds user.deleted events).
                assertThat(
                                jdbc.queryForObject("SELECT count(*) FROM processed_events WHERE event_id = ?",
                                                Integer.class, eventId))
                                .isEqualTo(1);
        }

        @Autowired
        private UserDeletedListener userDeleted;

        /**
         * TP-16, TP-103 step 3: the user is booked on travel A (with someone else) and
         * on travel B, neither with a copy (so both count as upcoming). The same event
         * twice: the user's two bookings stay, cancelled and without a user, the other
         * traveler's is untouched, and each travel has one place back, once.
         */
        @Test
        void sameUserDeletedEventTwiceCancelsTheUsersBookingsAndFreesTheirPlacesOnce() {
                UUID user = UUID.randomUUID();
                UUID other = UUID.randomUUID();
                UUID travelA = UUID.randomUUID();
                UUID travelB = UUID.randomUUID();
                jdbc.update("INSERT INTO travel_seats (travel_id, booked) VALUES (?, 2), (?, 1)", travelA, travelB);
                Booking onA = bookings.saveAndFlush(new Booking(travelA, user));
                bookings.saveAndFlush(new Booking(travelA, other));
                Booking onB = bookings.saveAndFlush(new Booking(travelB, user));
                UUID eventId = UUID.randomUUID();
                String body = "{\"eventId\":\"" + eventId + "\",\"userId\":\"" + user + "\"}";
                Message event = new Message(body.getBytes(StandardCharsets.UTF_8), new MessageProperties());

                userDeleted.onUserDeleted(event);
                userDeleted.onUserDeleted(event);

                assertThat(jdbc.queryForObject("SELECT count(*) FROM bookings WHERE user_id = ?", Integer.class, user))
                                .isZero();
                assertThat(jdbc.queryForList("SELECT status FROM bookings WHERE id IN (?, ?) AND user_id IS NULL",
                                String.class,
                                onA.getId(), onB.getId())).containsExactly("CANCELLED", "CANCELLED");
                assertThat(jdbc.queryForList("SELECT status FROM bookings WHERE user_id = ?", String.class, other))
                                .containsExactly("CONFIRMED");
                assertThat(jdbc.queryForObject("SELECT booked FROM travel_seats WHERE travel_id = ?", Integer.class,
                                travelA))
                                .isEqualTo(1);
                assertThat(jdbc.queryForObject("SELECT booked FROM travel_seats WHERE travel_id = ?", Integer.class,
                                travelB))
                                .isZero();
                assertThat(
                                jdbc.queryForObject("SELECT count(*) FROM processed_events WHERE event_id = ?",
                                                Integer.class, eventId))
                                .isEqualTo(1);
        }
}
