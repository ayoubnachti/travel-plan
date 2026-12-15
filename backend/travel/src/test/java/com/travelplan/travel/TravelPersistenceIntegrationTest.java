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
import com.travelplan.travel.domain.Travel;
import com.travelplan.travel.repository.TravelRepository;
import java.time.LocalDate;
import com.travelplan.travel.travel.TravelService;
import java.time.Instant;
import java.util.List;
import com.travelplan.travel.messaging.outbox.OutboxEventRepository;

@SpringBootTest(properties = {
        "spring.cloud.vault.enabled=false",
        "spring.config.on-not-found=ignore",
        "eureka.client.register-with-eureka=false",
        "eureka.client.fetch-registry=false",
        "spring.jpa.hibernate.ddl-auto=validate",
        "travelplan.outbox.relay.enabled=false"
})

@Testcontainers
class TravelPersistenceIntegrationTest {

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
                Integer.class)).isEqualTo(3);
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
    void deletingTravelCascadesToAllChildTables(@Autowired org.springframework.jdbc.core.JdbcTemplate jdbcTemplate,
            @Autowired TravelService travelService, @Autowired TravelRepository travelRepository) {

        UUID travelId = UUID.randomUUID();

        jdbcTemplate.update("""
                INSERT INTO travels
                    (id, title, start_date, end_date, capacity, manager_id)
                VALUES (?, ?, ?, ?, ?, ?)
                """, travelId, "Cascade test", java.sql.Date.valueOf("2026-12-10"), java.sql.Date.valueOf("2026-12-20"),
                10, UUID.randomUUID());

        jdbcTemplate.update("INSERT INTO destinations (id, travel_id, name) VALUES (?, ?, ?)", UUID.randomUUID(),
                travelId, "Oujda");

        jdbcTemplate.update("INSERT INTO activities (id, travel_id, type, name) VALUES (?, ?, ?, ?)", UUID.randomUUID(),
                travelId, "CULTURE", "Museum");

        jdbcTemplate.update("INSERT INTO accommodations (id, travel_id, type, name) VALUES (?, ?, ?, ?)",
                UUID.randomUUID(), travelId, "HOTEL", "Hotel Test");

        jdbcTemplate.update("INSERT INTO transports (id, travel_id, type, name) VALUES (?, ?, ?, ?)", UUID.randomUUID(),
                travelId, "BUS", "Bus Test");

        travelService.delete(travelId);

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

    private int countChildren(org.springframework.jdbc.core.JdbcTemplate jdbcTemplate, String table, UUID travelId) {

        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE travel_id = ?", Integer.class,
                travelId);
    }

    @Test
    void repositorySavesAndFindsTravelById(@Autowired TravelRepository travelRepository) {

        Travel travel = new Travel("Morocco Tour", "Explore Morocco", LocalDate.of(2027, 1, 10),
                LocalDate.of(2027, 1, 15), 20, UUID.randomUUID());

        Travel saved = travelRepository.saveAndFlush(travel);

        assertThat(travelRepository.findById(saved.getId())).isPresent().get().extracting(Travel::getTitle)
                .isEqualTo("Morocco Tour");
    }

    @Test
    void repositoryFindsTravelsByManagerId(@Autowired TravelRepository travelRepository) {

        UUID managerId = UUID.randomUUID();

        Travel first = new Travel("First Travel", null, LocalDate.of(2027, 2, 1), LocalDate.of(2027, 2, 5), 10,
                managerId);

        Travel second = new Travel("Second Travel", null, LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 5), 15,
                managerId);

        Travel anotherManagerTravel = new Travel("Other Manager Travel", null, LocalDate.of(2027, 4, 1),
                LocalDate.of(2027, 4, 5), 10, UUID.randomUUID());

        travelRepository.saveAllAndFlush(java.util.List.of(first, second, anotherManagerTravel));

        assertThat(travelRepository.findAllByManagerId(managerId)).hasSize(2).extracting(Travel::getTitle)
                .containsExactlyInAnyOrder("First Travel", "Second Travel");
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

        assertThat(firstWorkerClaims).containsExactly(eventId);

        List<UUID> secondWorkerClaims = outboxEventRepository.claimPendingEventIds("worker-2", now.plusSeconds(10),
                now.plusSeconds(70), 20);

        assertThat(secondWorkerClaims).isEmpty();

        List<UUID> retryClaims = outboxEventRepository.claimPendingEventIds("worker-2", leaseExpiresAt.plusSeconds(1),
                leaseExpiresAt.plusSeconds(61), 20);

        assertThat(retryClaims).containsExactly(eventId);
    }

}
