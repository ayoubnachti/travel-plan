package com.travelplan.booking.booking;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import com.travelplan.booking.client.TravelApi.TravelInfo;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The row lock against a real PostgreSQL (ADR-007): many requests at the same
 * moment can't take more places than the capacity, and the same traveler can't
 * be booked twice.
 */
@SpringBootTest(properties = {"eureka.client.register-with-eureka=false", "eureka.client.fetch-registry=false",
        "spring.cloud.vault.enabled=false", "spring.config.on-not-found=ignore",
        "travelplan.outbox.relay.enabled=false",
        // No RabbitMQ in these tests: the consumer is called directly.
        "spring.rabbitmq.listener.simple.auto-startup=false"})
@Testcontainers
class BookingConcurrencyTest {

    private static final int CAPACITY = 5;
    private static final int REQUESTS = 20;
    private static final LocalDate START = LocalDate.of(2027, 1, 10);

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7");

    @Autowired
    private BookingWriter writer;

    @Autowired
    private TravelSeatsRepository seats;

    @Autowired
    private BookingRepository bookings;

    @Test
    void twentyTravelersAtOnceOnFivePlacesGetExactlyFive() throws Exception {
        UUID travel = UUID.randomUUID();

        int booked = runAtOnce(UUID::randomUUID, travel);

        assertThat(booked).isEqualTo(CAPACITY);
        assertThat(bookings.findActiveByTravelId(travel)).hasSize(CAPACITY);
        assertThat(seats.findById(travel)).get().extracting(TravelSeats::getBooked).isEqualTo(CAPACITY);
    }

    @Test
    void sameTravelerTwentyTimesAtOnceIsBookedOnce() throws Exception {
        UUID travel = UUID.randomUUID();
        UUID traveler = UUID.randomUUID();

        int booked = runAtOnce(() -> traveler, travel);

        assertThat(booked).isEqualTo(1);
        assertThat(seats.findById(travel)).get().extracting(TravelSeats::getBooked).isEqualTo(1);
    }

    /**
     * {@link #REQUESTS} threads wait at a latch, then all call {@code writer.add}
     * together.
     *
     * @return how many bookings succeeded (the others got a 409)
     */
    private int runAtOnce(Supplier<UUID> travelerForEachRequest, UUID travel) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(REQUESTS)) {
            for (int i = 0; i < REQUESTS; i++) {
                UUID traveler = travelerForEachRequest.get();
                results.add(pool.submit(() -> {
                    start.await();
                    try {
                        writer.add(new TravelInfo(travel, "Concurrency", START, START.plusDays(6), CAPACITY,
                                UUID.randomUUID(), 0, null), traveler);
                        return true;
                    } catch (BookingConflictException _) {
                        return false;
                    }
                }));
            }
            start.countDown();
            int booked = 0;
            for (Future<Boolean> result : results) {
                if (result.get(30, SECONDS)) {
                    booked++;
                }
            }
            return booked;
        }
    }
}
