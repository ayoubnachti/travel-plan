package com.travelplan.booking.booking;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import com.travelplan.booking.client.TravelApi.TravelInfo;
import com.travelplan.booking.event.UserDeletedListener;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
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
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Subscribe and cancel against a real PostgreSQL (TP-103): cancelled bookings
 * stay, a place is freed once, and the travel copy follows the version rule.
 */
@SpringBootTest(properties = {"eureka.client.register-with-eureka=false", "eureka.client.fetch-registry=false",
        "spring.cloud.vault.enabled=false", "spring.config.on-not-found=ignore",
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
    private UserDeletedListener userDeleted;

    @Autowired
    private JdbcTemplate jdbc;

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
                    assertThat(row.get("id")).isEqualTo(first.getId());
                    assertThat(row.get("status")).isEqualTo("CANCELLED");
                    assertThat(row.get("cancelled_at")).isNotNull();
                }, row -> {
                    assertThat(row.get("id")).isEqualTo(second.getId());
                    assertThat(row.get("status")).isEqualTo("CONFIRMED");
                    assertThat(row.get("cancelled_at")).isNull();
                });
        assertThat(booked(travelId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT title FROM travel_copies WHERE travel_id = ?", String.class, travelId))
                .isEqualTo("Desert week");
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

    /**
     * Until TP-103 step 3: user.deleted looks at active bookings only, so the
     * cancelled row does not stop the place from coming back.
     */
    @Test
    void userDeletedWithOneCancelledAndOneActiveBookingOnTheSameTravelFreesOnePlace() {
        UUID travelId = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        Booking cancelled = writer.add(travel(travelId, 5), user);
        writer.cancel(cancelled.getId(), travelId);
        writer.add(travel(travelId, 5), user);
        writer.add(travel(travelId, 5), UUID.randomUUID());
        assertThat(booked(travelId)).isEqualTo(2);

        String body = "{\"eventId\":\"" + UUID.randomUUID() + "\",\"userId\":\"" + user + "\"}";
        userDeleted.onUserDeleted(new Message(body.getBytes(StandardCharsets.UTF_8), new MessageProperties()));

        assertThat(booked(travelId)).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT status FROM bookings WHERE user_id = ?", String.class, user))
                .containsExactly("CANCELLED");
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
