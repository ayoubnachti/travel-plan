package com.travelplan.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;

import com.travelplan.booking.booking.BookingService.MyTripView;
import com.travelplan.booking.client.TravelApi.TravelInfo;
import com.travelplan.booking.event.TravelDeletedListener;
import com.travelplan.booking.event.TravelSavedListener;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
 * The {@code travel.saved} reader against a real PostgreSQL (TP-103 step 6):
 * the version rule, "deleted wins", and My trips reading the new copy. The
 * reader is called directly, each call is its own transaction, and every check
 * reads the database after the commit. Today is 2026-12-22 (UTC), from a fixed
 * {@link Clock}.
 */
@SpringBootTest(properties = {"eureka.client.register-with-eureka=false", "eureka.client.fetch-registry=false",
        "spring.cloud.vault.enabled=false", "spring.config.on-not-found=ignore",
        "travelplan.outbox.relay.enabled=false",
        // No RabbitMQ in these tests: the readers are called directly.
        "spring.rabbitmq.listener.simple.auto-startup=false"})
@Testcontainers
class TravelSavedDatabaseTest {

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
    private TravelSavedListener travelSaved;

    @Autowired
    private TravelDeletedListener travelDeleted;

    @Autowired
    private BookingWriter writer;

    @Autowired
    private BookingService service;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void newTravelGetsACopy() {
        UUID travelId = UUID.randomUUID();

        travelSaved.onTravelSaved(saved(travelId, 0, "Desert week", TODAY.plusDays(20), "0", 12));

        Map<String, Object> copy = copy(travelId);
        assertThat(copy).containsEntry("version", 0L).containsEntry("title", "Desert week")
                .containsEntry("capacity", 12).containsEntry("manager_id", MANAGER)
                .containsEntry("start_date", Date.valueOf(TODAY.plusDays(20)))
                .containsEntry("end_date", Date.valueOf(TODAY.plusDays(26)));
        assertThat((BigDecimal) copy.get("price")).isEqualByComparingTo("0");
        assertThat(copy.get("deleted_at")).isNull();
    }

    @Test
    void higherVersionReplacesTheWholeCopy() {
        UUID travelId = UUID.randomUUID();
        travelSaved.onTravelSaved(saved(travelId, 1, "Desert week", TODAY.plusDays(20), "499.00", 12));

        travelSaved.onTravelSaved(saved(travelId, 2, "Desert ten days", TODAY.plusDays(30), "650.50", 8));

        Map<String, Object> copy = copy(travelId);
        assertThat(copy).containsEntry("version", 2L).containsEntry("title", "Desert ten days")
                .containsEntry("capacity", 8).containsEntry("start_date", Date.valueOf(TODAY.plusDays(30)));
        assertThat((BigDecimal) copy.get("price")).isEqualByComparingTo("650.50");
    }

    /**
     * A republish sends the same version with a new event id: it repairs a wrong
     * copy.
     */
    @Test
    void sameVersionRepairsAWrongCopy() {
        UUID travelId = UUID.randomUUID();
        travelSaved.onTravelSaved(saved(travelId, 4, "Desert week", TODAY.plusDays(20), "499.00", 12));
        jdbc.update("UPDATE travel_copies SET title = 'wrong', price = 1 WHERE travel_id = ?", travelId);

        travelSaved.onTravelSaved(saved(travelId, 4, "Desert week", TODAY.plusDays(20), "499.00", 12));

        Map<String, Object> copy = copy(travelId);
        assertThat(copy).containsEntry("version", 4L).containsEntry("title", "Desert week");
        assertThat((BigDecimal) copy.get("price")).isEqualByComparingTo("499.00");
    }

    @Test
    void lowerVersionIsIgnored() {
        UUID travelId = UUID.randomUUID();
        travelSaved.onTravelSaved(saved(travelId, 5, "Newest title", TODAY.plusDays(20), "499.00", 12));

        travelSaved.onTravelSaved(saved(travelId, 4, "Older title", TODAY.plusDays(40), "10.00", 3));

        Map<String, Object> copy = copy(travelId);
        assertThat(copy).containsEntry("version", 5L).containsEntry("title", "Newest title").containsEntry("capacity",
                12);
    }

    /**
     * Deleted wins: a late or repeated travel.saved never brings a deleted travel
     * back.
     */
    @Test
    void deletedTravelIsIgnored() {
        UUID travelId = UUID.randomUUID();
        travelSaved.onTravelSaved(saved(travelId, 1, "Desert week", TODAY.plusDays(20), "499.00", 12));
        travelDeleted.onTravelDeleted(
                message("{\"eventId\":\"" + UUID.randomUUID() + "\",\"travelId\":\"" + travelId + "\"}"));

        travelSaved.onTravelSaved(saved(travelId, 9, "Back again", TODAY.plusDays(20), "499.00", 12));

        Map<String, Object> copy = copy(travelId);
        assertThat(copy).containsEntry("version", 1L).containsEntry("title", "Desert week");
        assertThat(copy.get("deleted_at")).isNotNull();
    }

    /**
     * My trips reads the copy: a new title and date show, and canCancel follows the
     * date.
     */
    @Test
    void myTripsShowsTheNewTitleAndDateAndCanCancelFollowsTheDate() {
        UUID travelId = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        writer.add(new TravelInfo(travelId, "Desert week", TODAY.plusDays(20), TODAY.plusDays(26), 5, MANAGER, 1,
                new BigDecimal("499.00")), user);
        assertThat(onlyTrip(user).canCancel()).isTrue();

        travelSaved.onTravelSaved(saved(travelId, 2, "Desert weekend", TODAY.plusDays(2), "499.00", 5));

        MyTripView moved = onlyTrip(user);
        assertThat(moved.trip().travel().title()).isEqualTo("Desert weekend");
        assertThat(moved.trip().travel().startDate()).isEqualTo(TODAY.plusDays(2));
        assertThat(moved.canCancel()).isFalse();

        travelSaved.onTravelSaved(saved(travelId, 3, "Desert weekend", TODAY.plusDays(3), "499.00", 5));

        assertThat(onlyTrip(user).canCancel()).isTrue();
    }

    private MyTripView onlyTrip(UUID user) {
        List<MyTripView> mine = service.myTrips(new Caller(user, "TRAVELER"));
        assertThat(mine).hasSize(1);
        return mine.getFirst();
    }

    private static Message saved(UUID travelId, long version, String title, LocalDate start, String price,
            int capacity) {
        String body = """
                {"eventId":"%s","occurredAt":"2026-12-22T11:00:00Z","travelId":"%s","version":%d,
                 "title":"%s","description":null,"startDate":"%s","endDate":"%s","durationDays":7,
                 "capacity":%d,"price":%s,"managerId":"%s","destinations":[{"name":"Merzouga"}],
                 "activities":[],"accommodations":[],"transports":[]}""".formatted(UUID.randomUUID(), travelId, version,
                title, start, start.plusDays(6), capacity, price, MANAGER);
        return message(body);
    }

    private static Message message(String body) {
        return new Message(body.getBytes(StandardCharsets.UTF_8), new MessageProperties());
    }

    private Map<String, Object> copy(UUID travelId) {
        return jdbc.queryForMap("SELECT * FROM travel_copies WHERE travel_id = ?", travelId);
    }
}
