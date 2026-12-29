package com.travelplan.booking.booking;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.travelplan.booking.booking.BookingService.MyTripView;
import com.travelplan.booking.client.RemoteNotFoundException;
import com.travelplan.booking.client.TravelApi.TravelInfo;
import com.travelplan.booking.event.TravelDeletedListener;
import com.travelplan.booking.event.UserDeletedListener;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * {@code travel.deleted} and {@code user.deleted} against a real PostgreSQL
 * (TP-103 step 3): bookings are kept, cancelled when they should be, places are
 * freed, and a deleted travel can't be booked. The consumers are called
 * directly, each call is its own transaction, and every check reads the
 * database after the commit (never the entities). Today is 2026-12-22 (UTC),
 * from a fixed {@link Clock}.
 */
@SpringBootTest(properties = {"eureka.client.register-with-eureka=false", "eureka.client.fetch-registry=false",
        "spring.cloud.vault.enabled=false", "spring.config.on-not-found=ignore",
        "travelplan.outbox.relay.enabled=false",
        // No RabbitMQ in these tests: the consumers are called directly.
        "spring.rabbitmq.listener.simple.auto-startup=false"})
@Testcontainers
class DeletedEventsDatabaseTest {

    private static final Instant NOW = Instant.parse("2026-12-22T12:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 22);
    private static final UUID MANAGER = UUID.randomUUID();

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7");

    @TestConfiguration
    static class FixedClock {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }

    @Autowired
    private BookingWriter writer;

    @Autowired
    private TravelCopyWriter copies;

    @Autowired
    private TravelDeletedListener travelDeleted;

    @Autowired
    private UserDeletedListener userDeleted;

    @Autowired
    private BookingService service;

    @Autowired
    private JdbcTemplate jdbc;

    // --- travel.deleted

    @Test
    void travelDeletedKeepsBothBookingsCancelsTheActiveOneAndKeepsTheCopysTitle() {
        UUID travelId = UUID.randomUUID();
        Booking old = writer.add(travelOn(travelId, TODAY.plusDays(20)), UUID.randomUUID());
        writer.cancel(old.getId(), travelId);
        Timestamp firstCancel = cancelledAt(old.getId());
        Booking active = writer.add(travelOn(travelId, TODAY.plusDays(20)), UUID.randomUUID());
        assertThat(booked(travelId)).isEqualTo(1);
        String event = deletedTravelEvent(travelId);

        travelDeleted.onTravelDeleted(message(event));
        travelDeleted.onTravelDeleted(message(event)); // same event again: same result

        assertThat(status(old.getId())).isEqualTo("CANCELLED");
        assertThat(cancelledAt(old.getId())).isEqualTo(firstCancel);
        assertThat(status(active.getId())).isEqualTo("CANCELLED");
        assertThat(cancelledAt(active.getId()).toInstant()).isEqualTo(NOW);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bookings WHERE travel_id = ?", Integer.class, travelId))
                .isEqualTo(2);
        assertThat(booked(travelId)).isZero();
        Map<String, Object> copy = copy(travelId);
        assertThat(copy).containsEntry("title", "Desert week");
        assertThat(((Timestamp) copy.get("deleted_at")).toInstant()).isEqualTo(NOW);
    }

    @Test
    void travelDeletedWithoutCopyOrSeatsRowLeavesADeletedCopyThatNoSaveChanges() {
        UUID travelId = UUID.randomUUID();

        travelDeleted.onTravelDeleted(message(deletedTravelEvent(travelId)));

        assertThat(copy(travelId)).containsEntry("title", null).containsEntry("version", null);
        assertThat(copy(travelId).get("deleted_at")).isNotNull();
        assertThat(booked(travelId)).isZero();
        assertThat(copies.save(new TravelCopy(travelId, 9, "Too late", TODAY.plusDays(20), TODAY.plusDays(26),
                new BigDecimal("499.00"), 12, MANAGER))).isZero();
        assertThat(copy(travelId)).containsEntry("title", null).containsEntry("version", null);
    }

    /** A second travel.deleted (another event id) keeps the first date. */
    @Test
    void travelDeletedTwiceWithDifferentEventIdsKeepsTheFirstDate() {
        UUID travelId = UUID.randomUUID();
        jdbc.update("INSERT INTO travel_copies (travel_id, deleted_at) VALUES (?, ?)", travelId,
                Timestamp.from(Instant.parse("2026-12-01T08:00:00Z")));

        travelDeleted.onTravelDeleted(message(deletedTravelEvent(travelId)));

        assertThat(((Timestamp) copy(travelId).get("deleted_at")).toInstant())
                .isEqualTo(Instant.parse("2026-12-01T08:00:00Z"));
    }

    /**
     * 404 as for an unknown travel, and nothing saved: no booking, no place, and no
     * seats row left behind by insertIfMissing (the whole transaction rolls back).
     */
    @Test
    void subscribeAfterTravelDeletedGives404AndSavesNothing() {
        UUID travelId = UUID.randomUUID();
        travelDeleted.onTravelDeleted(message(deletedTravelEvent(travelId)));

        TravelInfo deletedTravel = travelOn(travelId, TODAY.plusDays(20));
        UUID subscriber = UUID.randomUUID();
        assertThatThrownBy(() -> writer.add(deletedTravel, subscriber)).isInstanceOf(RemoteNotFoundException.class)
                .hasMessage("No travel with id " + travelId + ".");
        assertThat(bookingsOf(travelId)).isZero();
        assertThat(booked(travelId)).isZero();

        // A deleted copy without a seats row: the row insertIfMissing created is rolled
        // back.
        UUID noSeats = UUID.randomUUID();
        jdbc.update("INSERT INTO travel_copies (travel_id, deleted_at) VALUES (?, now())", noSeats);
        TravelInfo noSeatsTravel = travelOn(noSeats, TODAY.plusDays(20));
        UUID otherSubscriber = UUID.randomUUID();
        assertThatThrownBy(() -> writer.add(noSeatsTravel, otherSubscriber))
                .isInstanceOf(RemoteNotFoundException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM travel_seats WHERE travel_id = ?", Integer.class, noSeats))
                .isZero();
        assertThat(bookingsOf(noSeats)).isZero();
    }

    /**
     * Subscribe and travel.deleted at the same moment, many times: whichever takes
     * the seats lock first, no active booking is ever left on a deleted travel.
     */
    @Test
    void subscribeAndTravelDeletedAtOnceNeverLeaveAnActiveBooking() throws Exception {
        int rounds = 40;
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            for (int i = 0; i < rounds; i++) {
                UUID travelId = UUID.randomUUID();
                CountDownLatch start = new CountDownLatch(1);
                Future<?> subscribe = pool.submit(() -> {
                    start.await();
                    return writer.add(travelOn(travelId, TODAY.plusDays(20)), UUID.randomUUID());
                });
                Future<?> delete = pool.submit(() -> {
                    start.await();
                    travelDeleted.onTravelDeleted(message(deletedTravelEvent(travelId)));
                    return null;
                });
                start.countDown();
                delete.get(30, SECONDS);
                try {
                    subscribe.get(30, SECONDS);
                } catch (ExecutionException e) {
                    // travel.deleted won the lock: 404, nothing saved.
                    assertThat(e.getCause()).isInstanceOf(RemoteNotFoundException.class);
                }

                assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM bookings WHERE travel_id = ? AND status IN ('PENDING', 'CONFIRMED')",
                        Integer.class, travelId)).isZero();
                assertThat(booked(travelId)).isZero();
                assertThat(copy(travelId).get("deleted_at")).isNotNull();
            }
        }
    }

    /**
     * My trips after the travel is deleted: the trip is there, cancelled, with its
     * title.
     */
    @Test
    void myTripsShowsADeletedTravelsTripCancelledWithItsTitle() {
        UUID travelId = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        writer.add(travelOn(travelId, TODAY.plusDays(20)), user);

        travelDeleted.onTravelDeleted(message(deletedTravelEvent(travelId)));

        List<MyTripView> mine = service.myTrips(new Caller(user, "TRAVELER"));
        assertThat(mine).singleElement().satisfies(view -> {
            assertThat(view.trip().status()).isEqualTo(BookingStatus.CANCELLED);
            assertThat(view.trip().travel().title()).isEqualTo("Desert week");
            assertThat(view.trip().travelDeleted()).isTrue();
            assertThat(view.canCancel()).isFalse();
        });
    }

    // --- user.deleted

    @Test
    void userDeletedCancelsUpcomingBookingsKeepsStartedOnesAndRemovesTheUserEverywhere() {
        UUID user = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        UUID future = UUID.randomUUID();
        UUID today = UUID.randomUUID();
        UUID yesterday = UUID.randomUUID();
        UUID noCopy = UUID.randomUUID();
        UUID cancelledTravel = UUID.randomUUID();

        Booking onFuture = writer.add(travelOn(future, TODAY.plusDays(10)), user);
        Booking othersOnFuture = writer.add(travelOn(future, TODAY.plusDays(10)), other);
        Booking onToday = writer.add(travelOn(today, TODAY), user);
        Booking onYesterday = writer.add(travelOn(yesterday, TODAY.minusDays(1)), user);
        Booking onNoCopy = writer.add(travelOn(noCopy, TODAY.plusDays(10)), user);
        jdbc.update("DELETE FROM travel_copies WHERE travel_id = ?", noCopy);
        Booking alreadyCancelled = writer.add(travelOn(cancelledTravel, TODAY.plusDays(10)), user);
        writer.cancel(alreadyCancelled.getId(), cancelledTravel);
        Timestamp firstCancel = cancelledAt(alreadyCancelled.getId());
        UUID feedbackId = UUID.randomUUID();
        UUID reportId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO feedback (id, travel_id, user_id, rating, comment, created_at) VALUES (?, ?, ?, ?, ?, ?)",
                feedbackId, future, user, 5, "Retained rating", Timestamp.from(NOW));
        jdbc.update(
                "INSERT INTO reports (id, reporter_id, target_type, target_id, reason, created_at) VALUES (?, ?, ?, ?, ?, ?)",
                reportId, user, "MANAGER", UUID.randomUUID(), "Retained report", Timestamp.from(NOW));
        String event = "{\"eventId\":\"" + UUID.randomUUID() + "\",\"userId\":\"" + user + "\"}";

        userDeleted.onUserDeleted(message(event));
        userDeleted.onUserDeleted(message(event)); // same event again: same result

        assertBooking(onFuture, "CANCELLED", null);
        assertThat(cancelledAt(onFuture.getId()).toInstant()).isEqualTo(NOW);
        assertThat(booked(future)).isEqualTo(1);
        assertBooking(othersOnFuture, "CONFIRMED", other);

        assertBooking(onToday, "CANCELLED", null);
        assertThat(booked(today)).isZero();

        assertBooking(onYesterday, "CONFIRMED", null);
        assertThat(booked(yesterday)).isEqualTo(1);

        assertBooking(onNoCopy, "CANCELLED", null);
        assertThat(booked(noCopy)).isZero();

        assertBooking(alreadyCancelled, "CANCELLED", null);
        assertThat(cancelledAt(alreadyCancelled.getId())).isEqualTo(firstCancel);
        assertThat(booked(cancelledTravel)).isZero();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM bookings WHERE user_id = ?", Integer.class, user))
                .isZero();
        assertThat(jdbc.queryForMap("SELECT user_id, rating, comment FROM feedback WHERE id = ?", feedbackId))
                .containsEntry("user_id", null).containsEntry("rating", 5).containsEntry("comment", "Retained rating");
        assertThat(jdbc.queryForMap("SELECT reporter_id, reason FROM reports WHERE id = ?", reportId))
                .containsEntry("reporter_id", null).containsEntry("reason", "Retained report");
    }

    /**
     * One cancelled and one active booking of the user on the same travel: one
     * place back, both rows kept without the user.
     */
    @Test
    void userDeletedWithOneCancelledAndOneActiveBookingOnTheSameTravelFreesOnePlace() {
        UUID travelId = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        Booking cancelled = writer.add(travelOn(travelId, TODAY.plusDays(10)), user);
        writer.cancel(cancelled.getId(), travelId);
        Booking active = writer.add(travelOn(travelId, TODAY.plusDays(10)), user);
        writer.add(travelOn(travelId, TODAY.plusDays(10)), UUID.randomUUID());
        assertThat(booked(travelId)).isEqualTo(2);

        userDeleted.onUserDeleted(message("{\"eventId\":\"" + UUID.randomUUID() + "\",\"userId\":\"" + user + "\"}"));

        assertThat(booked(travelId)).isEqualTo(1);
        assertBooking(cancelled, "CANCELLED", null);
        assertBooking(active, "CANCELLED", null);
    }

    private void assertBooking(Booking booking, String status, UUID userId) {
        Map<String, Object> row = jdbc.queryForMap("SELECT status, user_id FROM bookings WHERE id = ?",
                booking.getId());
        assertThat(row).containsEntry("status", status).containsEntry("user_id", userId);
    }

    private static TravelInfo travelOn(UUID travelId, LocalDate start) {
        return new TravelInfo(travelId, "Desert week", start, start.plusDays(6), 5, MANAGER, 1,
                new BigDecimal("499.00"));
    }

    private static String deletedTravelEvent(UUID travelId) {
        return "{\"eventId\":\"" + UUID.randomUUID() + "\",\"travelId\":\"" + travelId + "\"}";
    }

    private static Message message(String body) {
        return new Message(body.getBytes(StandardCharsets.UTF_8), new MessageProperties());
    }

    private String status(UUID bookingId) {
        return jdbc.queryForObject("SELECT status FROM bookings WHERE id = ?", String.class, bookingId);
    }

    private Timestamp cancelledAt(UUID bookingId) {
        return jdbc.queryForObject("SELECT cancelled_at FROM bookings WHERE id = ?", Timestamp.class, bookingId);
    }

    private int bookingsOf(UUID travelId) {
        return jdbc.queryForObject("SELECT count(*) FROM bookings WHERE travel_id = ?", Integer.class, travelId);
    }

    private Map<String, Object> copy(UUID travelId) {
        return jdbc.queryForMap("SELECT * FROM travel_copies WHERE travel_id = ?", travelId);
    }

    private int booked(UUID travelId) {
        return jdbc.queryForObject("SELECT booked FROM travel_seats WHERE travel_id = ?", Integer.class, travelId);
    }
}
