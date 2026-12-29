package com.travelplan.catalog;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Full context with every store out of reach: Elasticsearch, Neo4j and RabbitMQ
 * point at a closed port. catalog must still start and stay UP (TP-101): the
 * gateway and Eureka read this health, and a store that is down must not drop
 * the replicas. Vault and Eureka are off.
 */
@SpringBootTest(properties = { "eureka.client.register-with-eureka=false", "eureka.client.fetch-registry=false",
        "spring.cloud.vault.enabled=false", "spring.config.on-not-found=ignore",
        "spring.elasticsearch.uris=http://127.0.0.1:1", "spring.neo4j.uri=bolt://127.0.0.1:1",
        "spring.rabbitmq.host=127.0.0.1", "spring.rabbitmq.port=1" })
@AutoConfigureMockMvc
class CatalogApplicationTests {

    @Autowired
    private MockMvc mvc;

    @Test
    void healthIsUpWithEveryStoreDown() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void readinessUsedByDockerIsUpWithEveryStoreDown() throws Exception {
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void pingWithoutTokenIs401() throws Exception {
        mvc.perform(get("/api/search/ping")).andExpect(status().isUnauthorized());
    }
}
