package com.travelplan.travel.travel;

import static org.assertj.core.api.Assertions.assertThat;

import com.travelplan.travel.domain.Travel;
import com.travelplan.travel.messaging.outbox.OutboxEventRepository;
import com.travelplan.travel.repository.TravelRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = {"spring.cloud.vault.enabled=false", "spring.config.on-not-found=ignore",
        "eureka.client.register-with-eureka=false", "eureka.client.fetch-registry=false",
        "spring.jpa.hibernate.ddl-auto=validate", "travelplan.outbox.relay.enabled=false"})
@Testcontainers
class TravelServiceIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7")
            .withDatabaseName("travel_service_test").withUsername("travel_test").withPassword("travel_test");

    @Autowired
    private TravelRepository travelRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private TravelService travelService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final JsonMapper json = JsonMapper.builder().build();

    @BeforeEach
    void clearDatabase() {
        outboxEventRepository.deleteAllInBatch();
        travelRepository.deleteAllInBatch();
    }

    @Test
    void childOnlyUpdateIncrementsVersionAndStoresThatSnapshotInOutbox() {
        UUID managerId = UUID.randomUUID();
        Travel travel = new Travel("Morocco Tour", "Explore Morocco", LocalDate.of(2027, 5, 1),
                LocalDate.of(2027, 5, 7), 20, new BigDecimal("499.00"), managerId);
        travel.addDestination("Old destination");
        travel = travelRepository.saveAndFlush(travel);
        long originalVersion = travel.getVersion();

        TravelDtos.UpdateTravelRequest request = new TravelDtos.UpdateTravelRequest("Morocco Tour", "Explore Morocco",
                LocalDate.of(2027, 5, 1), LocalDate.of(2027, 5, 7), 20, new BigDecimal("499.00"), originalVersion, null,
                List.of(new TravelDtos.DestinationRequest("New destination")), null, null, null);

        TravelDtos.TravelResponse response = travelService.update(travel.getId(), request, managerId, "TRAVEL_MANAGER");

        assertThat(response.version()).isEqualTo(originalVersion + 1);
        assertThat(response.destinations()).extracting(TravelDtos.DestinationResponse::name)
                .containsExactly("New destination");
        assertThat(outboxEventRepository.findAll()).singleElement().satisfies(event -> {
            assertThat(event.getEventType()).isEqualTo("travel.saved");
            assertThat(json.readTree(event.getPayload()).get("version").asLong()).isEqualTo(response.version());
        });
    }

    @Test
    void transactionRollbackRemovesTravelAndSavedEventTogether() {
        UUID managerId = UUID.randomUUID();
        TravelDtos.CreateTravelRequest request = new TravelDtos.CreateTravelRequest("Desert week", null,
                LocalDate.of(2027, 1, 10), LocalDate.of(2027, 1, 16), 12, new BigDecimal("499.00"), null,
                List.of(new TravelDtos.DestinationRequest("Merzouga")), null, null, null);
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        transaction.executeWithoutResult(status -> {
            travelService.create(request, managerId, "TRAVEL_MANAGER");
            status.setRollbackOnly();
        });

        assertThat(travelRepository.findAll()).isEmpty();
        assertThat(outboxEventRepository.findAll()).isEmpty();
    }
}
