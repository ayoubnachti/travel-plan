package com.travelplan.travel;

import com.travelplan.travel.messaging.outbox.OutboxEventRepository;
import com.travelplan.travel.repository.TravelRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import jakarta.persistence.EntityManager;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

@SpringBootTest(properties = {
        "eureka.client.register-with-eureka=false",
        "eureka.client.fetch-registry=false",
        "spring.cloud.vault.enabled=false",
        "spring.config.on-not-found=ignore",
        "travelplan.outbox.relay.enabled=false",
        "spring.autoconfigure.exclude=" +
                "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration," +
                "org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration"
})
class TravelApplicationTests {

    @MockitoBean
    private NamedParameterJdbcTemplate namedParameterJdbcTemplate;

    @MockitoBean
    private OutboxEventRepository outboxEventRepository;

    @MockitoBean
    private TravelRepository travelRepository;

    @MockitoBean
    private EntityManager entityManager;

    @Test
    void contextLoads() {
    }
}
