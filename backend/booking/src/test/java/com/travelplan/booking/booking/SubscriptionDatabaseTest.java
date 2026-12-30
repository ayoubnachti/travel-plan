package com.travelplan.booking.booking;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.travelplan.booking.client.TravelApi.TravelInfo;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Subscribe and cancel against a real PostgreSQL (TP-103): cancelled bookings
 * stay, a place is freed once, and the travel copy follows the version rule.
 * The deleted events are in DeletedEventsDatabaseTest.
 */
@SpringBootTest(properties = {"eureka.client.register-with-eureka=false", "eureka.client.fetch-registry=false",
        "spring.cloud.vault.enabled=false", "spring.config.on-not-found=ignore",
        "travelplan.outbox.relay.enabled=false",
        // No RabbitMQ in these tests: the consumer is called directly.
        "spring.rabbitmq.listener.simple.auto-startup=false"})
@Testcontainers
class SubscriptionDatabaseTest {

    private static final LocalDate START = LocalDate.of(2027, 1, 10);
    private static final UUID MANAGER = UUID.randomUUID();

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7");

    @Autowired
    private BookingWriter writer;

    @Autowired
    private TravelCopyWriter copies;

    @Autowired
    private MyTripsReader trips;

    @Autowired
    private BookingRepository bookings;

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void subscribeCancelSubscribeAgainGivesTwoRowsAndOnePlaceTaken() {
        UUID travelId = UUID.randomUUID();
        UUID user = UUID.randomUUID();

        Booking first = writer.add(travel(travelId, 5), user);
        writer.cancel(first.getId(), travelId);
        Booking second = writer.add(travel(travelId, 5), user);

        assertThat(jdbc.queryForList(
                "SELECT id, status, cancelled_at FROM bookings WHERE travel_id = ?" + " ORDER BY created_at", travelId))
                .satisfiesExactly(row -> {
                    assertThat(row).containsEntry("id", first.getId());
                    assertThat(row).containsEntry("status", "CANCELLED");
                    assertThat(row.get("cancelled_at")).isNotNull();
                }, row -> {
                    assertThat(row).containsEntry("id", second.getId());
                    assertThat(row).containsEntry("status", "CONFIRMED");
                    assertThat(row.get("cancelled_at")).isNull();
                });
        assertThat(booked(travelId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT title FROM travel_copies WHERE travel_id = ?", String.class, travelId))
                .isEqualTo("Desert week");
        assertThat(
                jdbc.queryForList(
                        "SELECT event_type FROM outbox_events WHERE aggregate_id IN "
                                + "(SELECT id FROM bookings WHERE travel_id=?) ORDER BY created_at",
                        String.class, travelId))
                .containsExactly("booking.confirmed", "booking.cancelled", "booking.confirmed");
    }

    @Test
    void bookingAndOutboxAreRolledBackTogether() {
        UUID travelId = UUID.randomUUID();
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            writer.add(travel(travelId, 5), UUID.randomUUID());
            throw new IllegalStateException("rollback transaction");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bookings WHERE travel_id=?", Integer.class, travelId))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events", Integer.class)).isZero();
    }

    @Test
    void twentyCancelsOfTheSameBookingAtOnceFreeExactlyOnePlace() throws Exception {
        UUID travelId = UUID.randomUUID();
        Booking booking = writer.add(travel(travelId, 5), UUID.randomUUID());
        writer.add(travel(travelId, 5), UUID.randomUUID());
        assertThat(booked(travelId)).isEqualTo(2);

        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(20)) {
            for (int i = 0; i < 20; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    writer.cancel(booking.getId(), travelId);
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> result : results) {
                result.get(30, SECONDS); // none fails: every cancel is a 204
            }
        }

        assertThat(booked(travelId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM bookings WHERE id = ?", String.class, booking.getId()))
                .isEqualTo("CANCELLED");
    }

    @Test
    void travelCopyFirstInsertThenSameOrHigherVersionReplacesLowerIsIgnored() {
        UUID travelId = UUID.randomUUID();

        assertThat(copies.save(copy(travelId, 3, "First"))).isEqualTo(1);
        assertThat(copy(travelId)).containsEntry("version", 3L).containsEntry("title", "First");

        assertThat(copies.save(copy(travelId, 3, "Republished"))).isEqualTo(1);
        assertThat(copy(travelId)).containsEntry("version", 3L).containsEntry("title", "Republished");

        assertThat(copies.save(copy(travelId, 2, "Old"))).isZero();
        assertThat(copy(travelId)).containsEntry("version", 3L).containsEntry("title", "Republished");

        assertThat(copies.save(copy(travelId, 4, "Newer"))).isEqualTo(1);
        assertThat(copy(travelId)).containsEntry("version", 4L).containsEntry("title", "Newer");
    }

    @Test
    void deletedTravelCopyIsNeverTouched() {
        UUID travelId = UUID.randomUUID();
        jdbc.update("INSERT INTO travel_copies (travel_id, deleted_at) VALUES (?, now())", travelId);

        assertThat(copies.save(copy(travelId, 9, "Too late"))).isZero();

        assertThat(copy(travelId)).containsEntry("title", null).containsEntry("version", null);
        assertThat(copy(travelId).get("deleted_at")).isNotNull();
    }

    // --- part B: the read queries

    /**
     * Latest start date first, then the bookings without a copy with details (none,
     * or a deleted copy without details) last. Cancelled bookings are listed too.
     */
    @Test
    void myTripsAreOrderedByStartDateWithTheBookingsWithoutACopyLast() {
        UUID user = UUID.randomUUID();
        UUID soon = UUID.randomUUID();
        UUID later = UUID.randomUUID();
        UUID noCopy = UUID.randomUUID();
        UUID deletedEmpty = UUID.randomUUID();
        Booking cancelledSoon = writer.add(travelOn(soon, START), user);
        writer.cancel(cancelledSoon.getId(), soon);
        Booking onLater = writer.add(travelOn(later, START.plusMonths(2)), user);
        jdbc.update("INSERT INTO travel_seats (travel_id, booked) VALUES (?, 1), (?, 1)", noCopy, deletedEmpty);
        jdbc.update("INSERT INTO bookings (id, travel_id, user_id, created_at) VALUES (?, ?, ?, now())",
                UUID.randomUUID(), noCopy, user);
        jdbc.update("INSERT INTO bookings (id, travel_id, user_id, created_at) VALUES (?, ?, ?, now())",
                UUID.randomUUID(), deletedEmpty, user);
        jdbc.update("INSERT INTO travel_copies (travel_id, deleted_at) VALUES (?, now())", deletedEmpty);
        writer.add(travelOn(UUID.randomUUID(), START), UUID.randomUUID()); // someone else's

        List<MyTrip> mine = trips.forUser(user);

        assertThat(mine).extracting(MyTrip::travelId).containsExactly(later, soon, mine.get(2).travelId(),
                mine.get(3).travelId());
        assertThat(mine.subList(2, 4)).extracting(MyTrip::travelId).containsExactlyInAnyOrder(noCopy, deletedEmpty);
        assertThat(mine.get(0).id()).isEqualTo(onLater.getId());
        assertThat(mine.get(0).travel()).isEqualTo(
                new MyTrip.Travel("Desert week", START.plusMonths(2), START.plusMonths(2).plusDays(6), MANAGER));
        assertThat(mine.get(1).status()).isEqualTo(BookingStatus.CANCELLED);
        assertThat(mine.get(1).cancelledAt()).isNotNull();
        assertThat(mine.subList(2, 4)).allSatisfy(trip -> assertThat(trip.travel()).isNull());
        assertThat(mine.stream().filter(trip -> trip.travelId().equals(deletedEmpty)).findFirst().orElseThrow()
                .travelDeleted()).isTrue();
    }

    @Test
    void subscriberListAndActiveCountCountActiveBookingsOnly() {
        UUID travelId = UUID.randomUUID();
        Booking cancelled = writer.add(travel(travelId, 5), UUID.randomUUID());
        writer.cancel(cancelled.getId(), travelId);
        Booking first = writer.add(travel(travelId, 5), UUID.randomUUID());
        Booking second = writer.add(travel(travelId, 5), UUID.randomUUID());

        assertThat(bookings.findActiveByTravelId(travelId)).extracting(Booking::getId).containsExactly(first.getId(),
                second.getId());
        assertThat(bookings.countActiveByTravelId(travelId)).isEqualTo(2);
        assertThat(bookings.countActiveByTravelId(UUID.randomUUID())).isZero();
    }

    private static TravelInfo travelOn(UUID travelId, LocalDate start) {
        return new TravelInfo(travelId, "Desert week", start, start.plusDays(6), 5, MANAGER, 1,
                new BigDecimal("499.00"));
    }

    private static TravelInfo travel(UUID travelId, int capacity) {
        return new TravelInfo(travelId, "Desert week", START, START.plusDays(6), capacity, MANAGER, 1,
                new BigDecimal("499.00"));
    }

    private static TravelCopy copy(UUID travelId, long version, String title) {
        return new TravelCopy(travelId, version, title, START, START.plusDays(6), new BigDecimal("499.00"), 12,
                MANAGER);
    }

    private Map<String, Object> copy(UUID travelId) {
        return jdbc.queryForMap("SELECT * FROM travel_copies WHERE travel_id = ?", travelId);
    }

    private int booked(UUID travelId) {
        return jdbc.queryForObject("SELECT booked FROM travel_seats WHERE travel_id = ?", Integer.class, travelId);
    }
}
