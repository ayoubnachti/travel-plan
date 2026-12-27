package com.travelplan.catalog.search;

import static org.assertj.core.api.Assertions.assertThat;

import com.travelplan.catalog.CatalogApplication;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.elasticsearch.ElasticsearchContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import org.testcontainers.utility.DockerImageName;

@Testcontainers
@SpringBootTest(
        classes = CatalogApplication.class,
        properties = {
                "eureka.client.register-with-eureka=false",
                "eureka.client.fetch-registry=false",
                "spring.cloud.vault.enabled=false",
                "spring.config.on-not-found=ignore",
                "spring.neo4j.uri=bolt://127.0.0.1:1",
                "spring.rabbitmq.host=127.0.0.1",
                "spring.rabbitmq.port=1"
        })
class ElasticsearchIntegrationTest {

    private static final String ELASTICSEARCH_PASSWORD = "changeme";

    @Container
    static final ElasticsearchContainer ELASTICSEARCH = new ElasticsearchContainer(
            DockerImageName.parse("docker.elastic.co/elasticsearch/elasticsearch:9.5.7"))
            .withEnv("xpack.security.http.ssl.enabled", "false")
            .withEnv("xpack.security.transport.ssl.enabled", "false");

    @DynamicPropertySource
    static void elasticsearchProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.elasticsearch.uris", () -> "http://" + ELASTICSEARCH.getHttpHostAddress());
        registry.add("spring.elasticsearch.username", () -> "elastic");
        registry.add("spring.elasticsearch.password", () -> ELASTICSEARCH_PASSWORD);
    }

    @Autowired
    private ElasticsearchClient elasticsearchClient;

    @Autowired
    private SearchIndex searchIndex;

    @Test
    void shouldConnectToElasticsearch() throws Exception {
        assertThat(elasticsearchClient.ping().value()).isTrue();
    }

    @Test
    void searchesMappedTravelsAndIgnoresLowerVersions() {
        searchIndex.ensureIndex();
        UUID travelId = UUID.randomUUID();
        LocalDate start = LocalDate.now(ZoneOffset.UTC).plusDays(30);
        TravelSavedEvent current = event(UUID.randomUUID(), travelId, 3, "Sahara sunrise update", start);
        searchIndex.saved(current);
        searchIndex.saved(event(UUID.randomUUID(), travelId, 2, "Sahara sunrise old", start));

        SearchPage result = searchIndex.search("Sahara", 0, 20);
        assertThat(result.content()).hasSize(1);
        assertThat(result.content().getFirst().title()).isEqualTo("Sahara sunrise update");
        assertThat(searchIndex.suggest("Sa")).extracting(Suggestion::text).contains("Sahara sunrise update");
    }

    @Test
    void tombstonePreventsLateSavedEventsFromRestoringTravel() {
        searchIndex.ensureIndex();
        UUID travelId = UUID.randomUUID();
        LocalDate start = LocalDate.now(ZoneOffset.UTC).plusDays(30);
        searchIndex.deleted(new TravelDeletedEvent(UUID.randomUUID(), travelId));
        searchIndex.saved(event(UUID.randomUUID(), travelId, 1, "Tombstoned Merzouga", start));

        assertThat(searchIndex.search("Tombstoned", 0, 20).content()).isEmpty();
    }

    private static TravelSavedEvent event(UUID eventId, UUID travelId, long version, String title, LocalDate start) {
        return new TravelSavedEvent(eventId, travelId, version, title, "Desert trip", start, start.plusDays(4), 5,
                12, new BigDecimal("499.00"), UUID.randomUUID(), List.of(new NamedValue(null, "Merzouga")),
                List.of(), List.of(), List.of());
    }
}
