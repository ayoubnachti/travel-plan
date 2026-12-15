package com.travelplan.booking;

import static org.assertj.core.api.Assertions.assertThat;

import com.travelplan.booking.booking.Booking;
import com.travelplan.booking.booking.BookingRepository;
import com.travelplan.booking.booking.TravelSeats;
import com.travelplan.booking.booking.TravelSeatsRepository;
import com.travelplan.booking.event.TravelDeletedListener;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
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
 * Full context against a real PostgreSQL (same image as Compose): Flyway runs
 * and Hibernate validates the schema. Vault is off; the container's login
 * replaces the Vault one through {@code @ServiceConnection}.
 */
@SpringBootTest(properties = {"eureka.client.register-with-eureka=false", "eureka.client.fetch-registry=false",
        "spring.cloud.vault.enabled=false", "spring.config.on-not-found=ignore",
        // No RabbitMQ in these tests: the consumer is called directly.
        "spring.rabbitmq.listener.simple.auto-startup=false"})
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
    void flywayCreatesTheBookingTables() {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE success", Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public'"
                + " AND table_name IN ('travel_seats', 'bookings', 'processed_events')", Integer.class)).isEqualTo(3);
    }

    @Test
    void deletingTheSeatsRowDeletesThatTravelsBookings() {
        UUID travelId = UUID.randomUUID();
        seats.saveAndFlush(new TravelSeats(travelId));
        bookings.saveAndFlush(new Booking(travelId, UUID.randomUUID()));

        seats.deleteById(travelId);
        seats.flush();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM bookings WHERE travel_id = ?", Integer.class, travelId))
                .isZero();
    }

    @Autowired
    private TravelDeletedListener travelDeleted;

    @Test
    void sameTravelDeletedEventTwiceDeletesTheBookingsOnce() {
        UUID travelId = UUID.randomUUID();
        seats.saveAndFlush(new TravelSeats(travelId));
        bookings.saveAndFlush(new Booking(travelId, UUID.randomUUID()));
        String body = "{\"eventId\":\"" + UUID.randomUUID() + "\",\"travelId\":\"" + travelId + "\"}";
        Message event = new Message(body.getBytes(StandardCharsets.UTF_8), new MessageProperties());

        travelDeleted.onTravelDeleted(event);
        travelDeleted.onTravelDeleted(event);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM bookings WHERE travel_id = ?", Integer.class, travelId))
                .isZero();
        assertThat(seats.existsById(travelId)).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM processed_events", Integer.class)).isEqualTo(1);
    }

}
