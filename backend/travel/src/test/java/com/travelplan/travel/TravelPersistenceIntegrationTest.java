package com.travelplan.travel;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import com.travelplan.travel.domain.Travel;
import com.travelplan.travel.repository.TravelRepository;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.math.BigDecimal;
import com.travelplan.travel.travel.TravelService;
import java.time.Instant;
import java.util.List;
import com.travelplan.travel.messaging.outbox.OutboxEventRepository;
import com.travelplan.travel.client.BookingApi;
import com.travelplan.travel.client.BookingApi.ActiveCount;
import com.travelplan.travel.client.DependencyUnavailableException;
import com.travelplan.travel.service.TravelConflictException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.mockito.BDDMockito.given;

@SpringBootTest(properties = {"spring.cloud.vault.enabled=false", "spring.config.on-not-found=ignore",
        "eureka.client.register-with-eureka=false", "eureka.client.fetch-registry=false",
        "spring.jpa.hibernate.ddl-auto=validate", "travelplan.outbox.relay.enabled=false"})

@Testcontainers
class TravelPersistenceIntegrationTest {

    /** Booking's answer before a delete (TP-103): set per test. */
    @MockitoBean
    private BookingApi bookingApi;

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7").withDatabaseName("travel_test")
            .withUsername("travel_test").withPassword("travel_test");

    @Test
    void flywayCreatesSchemaAndHibernateValidatesIt(
            @Autowired org.springframework.jdbc.core.JdbcTemplate jdbcTemplate) {

        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM information_schema.tables "
                + "WHERE table_schema = 'public' " + "AND table_name IN ('travels', 'destinations', 'activities', "
                + "'accommodations', 'transports')", Integer.class)).isEqualTo(5);

        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM flyway_schema_history WHERE success = true",
                Integer.class)).isEqualTo(5);

        assertThat(jdbcTemplate.queryForObject("""
                SELECT numeric_precision
                FROM information_schema.columns
                WHERE table_schema = 'public'
                  AND table_name = 'travels'
                  AND column_name = 'price'
                """, Integer.class)).isEqualTo(10);

        assertThat(jdbcTemplate.queryForObject("""
                SELECT numeric_scale
                FROM information_schema.columns
                WHERE table_schema = 'public'
                  AND table_name = 'travels'
                  AND column_name = 'price'
                """, Integer.class)).isEqualTo(2);
    }

    @Test
    void databaseRejectsEndDateBeforeStartDate(@Autowired org.springframework.jdbc.core.JdbcTemplate jdbcTemplate) {

        UUID id = UUID.randomUUID();
        java.sql.Date startDate = java.sql.Date.valueOf("2026-12-20");
        java.sql.Date endDate = java.sql.Date.valueOf("2026-12-10");
        UUID managerId = UUID.randomUUID();

        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO travels
                    (id, title, start_date, end_date, capacity, manager_id)
                VALUES (?, ?, ?, ?, ?, ?)
                """, id, "Invalid travel", startDate, endDate, 10, managerId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void databaseRejectsZeroCapacity(@Autowired org.springframework.jdbc.core.JdbcTemplate jdbcTemplate) {

        UUID id = UUID.randomUUID();
        java.sql.Date startDate = java.sql.Date.valueOf("2026-12-10");
        java.sql.Date endDate = java.sql.Date.valueOf("2026-12-20");
        UUID managerId = UUID.randomUUID();

        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO travels
                    (id, title, start_date, end_date, capacity, manager_id)
                VALUES (?, ?, ?, ?, ?, ?)
                """, id, "Invalid capacity", startDate, endDate, 0, managerId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void priceDefaultsForPhaseOneTravelsAndDatabaseEnforcesRange(
            @Autowired org.springframework.jdbc.core.JdbcTemplate jdbcTemplate) {
        UUID historicalId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO travels (id, title, start_date, end_date, capacity, manager_id)
                VALUES (?, ?, ?, ?, ?, ?)
                """, historicalId, "Historical travel", java.sql.Date.valueOf("2027-01-01"),
                java.sql.Date.valueOf("2027-01-03"), 10, UUID.randomUUID());

        assertThat(
                jdbcTemplate.queryForObject("SELECT price FROM travels WHERE id = ?", BigDecimal.class, historicalId))
                .isEqualByComparingTo("0.00");

        for (BigDecimal price : List.of(new BigDecimal("-0.01"), new BigDecimal("100000.01"))) {
            UUID id = UUID.randomUUID();
            assertThatThrownBy(() -> jdbcTemplate.update("""
                    INSERT INTO travels (id, title, start_date, end_date, capacity, price, manager_id)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """, id, "Invalid price", java.sql.Date.valueOf("2027-01-01"), java.sql.Date.valueOf("2027-01-03"),
                    10, price, UUID.randomUUID())).isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    @Test
    void deletingTravelCascadesToAllChildTables(@Autowired org.springframework.jdbc.core.JdbcTemplate jdbcTemplate,
            @Autowired TravelService travelService, @Autowired TravelRepository travelRepository) {

        UUID travelId = UUID.randomUUID();
        UUID managerId = UUID.randomUUID();

        jdbcTemplate.update("""
                INSERT INTO travels
                    (id, title, start_date, end_date, capacity, manager_id)
                VALUES (?, ?, ?, ?, ?, ?)
                """, travelId, "Cascade test", java.sql.Date.valueOf("2026-12-10"), java.sql.Date.valueOf("2026-12-20"),
                10, managerId);

        jdbcTemplate.update("INSERT INTO destinations (id, travel_id, name) VALUES (?, ?, ?)", UUID.randomUUID(),
                travelId, "Oujda");

        jdbcTemplate.update("INSERT INTO activities (id, travel_id, type, name) VALUES (?, ?, ?, ?)", UUID.randomUUID(),
                travelId, "CULTURE", "Museum");

        jdbcTemplate.update("INSERT INTO accommodations (id, travel_id, type, name) VALUES (?, ?, ?, ?)",
                UUID.randomUUID(), travelId, "HOTEL", "Hotel Test");

        jdbcTemplate.update("INSERT INTO transports (id, travel_id, type, name) VALUES (?, ?, ?, ?)", UUID.randomUUID(),
                travelId, "BUS", "Bus Test");

        given(bookingApi.active(travelId)).willReturn(new ActiveCount(0));

        travelService.delete(travelId, UUID.randomUUID(), "ADMIN");

        assertThat(jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM outbox_events
                WHERE aggregate_id = ?
                  AND event_type = 'travel.deleted'
                """, Integer.class, travelId)).isEqualTo(1);

        assertThat(jdbcTemplate.queryForObject("""
                SELECT published_at
                FROM outbox_events
                WHERE aggregate_id = ?
                  AND event_type = 'travel.deleted'
                """, java.sql.Timestamp.class, travelId)).isNull();

        assertThat(travelRepository.findById(travelId)).isEmpty();

        assertThat(countChildren(jdbcTemplate, "destinations", travelId)).isZero();
        assertThat(countChildren(jdbcTemplate, "activities", travelId)).isZero();
        assertThat(countChildren(jdbcTemplate, "accommodations", travelId)).isZero();
        assertThat(countChildren(jdbcTemplate, "transports", travelId)).isZero();
    }

    /**
     * 409 (an active booking) and 503 (booking down): the travel stays and no
     * outbox row is written.
     */
    @Test
    void refusedDeleteKeepsTheTravelAndWritesNoOutboxRow(
            @Autowired org.springframework.jdbc.core.JdbcTemplate jdbcTemplate, @Autowired TravelService travelService,
            @Autowired TravelRepository travelRepository) {
        UUID withBooking = insertTravel(jdbcTemplate, "Has a booking");
        UUID bookingDown = insertTravel(jdbcTemplate, "Booking down");
        given(bookingApi.active(withBooking)).willReturn(new ActiveCount(1));
        given(bookingApi.active(bookingDown)).willThrow(new DependencyUnavailableException("booking", null));

        UUID adminId = UUID.randomUUID();
        assertThatThrownBy(() -> travelService.delete(withBooking, adminId, "ADMIN"))
                .isInstanceOf(TravelConflictException.class);
        UUID otherAdminId = UUID.randomUUID();
        assertThatThrownBy(() -> travelService.delete(bookingDown, otherAdminId, "ADMIN"))
                .isInstanceOf(DependencyUnavailableException.class);

        for (UUID travelId : List.of(withBooking, bookingDown)) {
            assertThat(travelRepository.findById(travelId)).isPresent();
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE aggregate_id = ?",
                    Integer.class, travelId)).isZero();
            assertThat(countChildren(jdbcTemplate, "destinations", travelId)).isEqualTo(1);
        }
    }

    private static UUID insertTravel(org.springframework.jdbc.core.JdbcTemplate jdbcTemplate, String title) {
        UUID travelId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO travels
                    (id, title, start_date, end_date, capacity, manager_id)
                VALUES (?, ?, ?, ?, ?, ?)
                """, travelId, title, java.sql.Date.valueOf("2027-02-10"), java.sql.Date.valueOf("2027-02-20"), 10,
                UUID.randomUUID());
        jdbcTemplate.update("INSERT INTO destinations (id, travel_id, name) VALUES (?, ?, ?)", UUID.randomUUID(),
                travelId, "Oujda");
        return travelId;
    }

    private int countChildren(org.springframework.jdbc.core.JdbcTemplate jdbcTemplate, String table, UUID travelId) {

        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE travel_id = ?", Integer.class,
                travelId);
    }

    @Test
    void repositorySavesAndFindsTravelById(@Autowired TravelRepository travelRepository) {

        Travel travel = new Travel("Morocco Tour", "Explore Morocco", LocalDate.of(2027, 1, 10),
                LocalDate.of(2027, 1, 15), 20, new BigDecimal("499.00"), UUID.randomUUID());

        Travel saved = travelRepository.saveAndFlush(travel);

        assertThat(travelRepository.findById(saved.getId())).isPresent().get().extracting(Travel::getTitle)
                .isEqualTo("Morocco Tour");
        assertThat(travelRepository.findById(saved.getId())).isPresent().get().extracting(Travel::getPrice)
                .isEqualTo(new BigDecimal("499.00"));
    }

    @Test
    void repositoryFindsTravelsByManagerId(@Autowired TravelRepository travelRepository) {

        UUID managerId = UUID.randomUUID();

        Travel first = new Travel("First Travel", null, LocalDate.of(2027, 2, 1), LocalDate.of(2027, 2, 5), 10,
                new BigDecimal("100.00"), managerId);

        Travel second = new Travel("Second Travel", null, LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 5), 15,
                new BigDecimal("125.50"), managerId);

        Travel anotherManagerTravel = new Travel("Other Manager Travel", null, LocalDate.of(2027, 4, 1),
                LocalDate.of(2027, 4, 5), 10, new BigDecimal("100.00"), UUID.randomUUID());

        travelRepository.saveAllAndFlush(java.util.List.of(first, second, anotherManagerTravel));

        assertThat(travelRepository.findAllByManagerId(managerId)).hasSize(2).extracting(Travel::getTitle)
                .containsExactlyInAnyOrder("First Travel", "Second Travel");
    }

    @Test
    void upcomingQueryIncludesTodayAndFutureTravelsInStartDateOrder(@Autowired TravelRepository travelRepository) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        UUID managerId = UUID.randomUUID();
        Travel past = new Travel("Past TP102", null, today.minusDays(1), today.minusDays(1), 1, BigDecimal.ZERO,
                managerId);
        Travel todayTravel = new Travel("Today TP102", null, today, today, 1, BigDecimal.ZERO, managerId);
        Travel future = new Travel("Future TP102", null, today.plusDays(2), today.plusDays(3), 1, BigDecimal.ZERO,
                managerId);
        travelRepository.saveAllAndFlush(List.of(past, todayTravel, future));

        var page = travelRepository.findAllByStartDateGreaterThanEqual(today,
                PageRequest.of(0, 100, Sort.by(Sort.Order.asc("startDate"), Sort.Order.asc("id"))));

        assertThat(page.getContent()).extracting(Travel::getId).contains(todayTravel.getId(), future.getId())
                .doesNotContain(past.getId());
        assertThat(page.getContent()).extracting(Travel::getStartDate).isSorted();
    }

    @Test
    void claimingPreventsDuplicateClaimsAndAllowsReclaimAfterLeaseExpires(
            @Autowired org.springframework.jdbc.core.JdbcTemplate jdbcTemplate,
            @Autowired OutboxEventRepository outboxEventRepository) {

        UUID eventId = UUID.randomUUID();
        UUID travelId = UUID.randomUUID();

        jdbcTemplate.update("""
                INSERT INTO outbox_events (id, aggregate_id, event_type, payload)
                VALUES (?, ?, ?, ?::jsonb)
                """, eventId, travelId, "travel.deleted", """
                {"eventId":"%s","travelId":"%s"}
                """.formatted(eventId, travelId));

        Instant now = Instant.now();
        Instant leaseExpiresAt = now.plusSeconds(60);

        List<UUID> firstWorkerClaims = outboxEventRepository.claimPendingEventIds("worker-1", now, leaseExpiresAt, 20);

        assertThat(firstWorkerClaims).contains(eventId);

        List<UUID> secondWorkerClaims = outboxEventRepository.claimPendingEventIds("worker-2", now.plusSeconds(10),
                now.plusSeconds(70), 20);

        assertThat(secondWorkerClaims).isEmpty();

        List<UUID> retryClaims = outboxEventRepository.claimPendingEventIds("worker-2", leaseExpiresAt.plusSeconds(1),
                leaseExpiresAt.plusSeconds(61), 20);

        assertThat(retryClaims).contains(eventId);
    }

}
