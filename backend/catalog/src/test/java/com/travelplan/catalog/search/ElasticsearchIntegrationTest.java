package com.travelplan.catalog.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.mapping.Property;
import com.travelplan.catalog.CatalogApplication;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.elasticsearch.ElasticsearchContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * The search copy against a real Elasticsearch (Testcontainers, needs Docker):
 * mapping, search, suggest, version rule, tombstone, and the reader's JSON.
 * Search is near real time, so each test refreshes the index before it
 * searches.
 */
@Testcontainers
@AutoConfigureMockMvc
@SpringBootTest(classes = CatalogApplication.class, properties = {"eureka.client.register-with-eureka=false",
        "eureka.client.fetch-registry=false", "spring.cloud.vault.enabled=false", "spring.config.on-not-found=ignore",
        "spring.neo4j.uri=bolt://127.0.0.1:1", "spring.rabbitmq.host=127.0.0.1", "spring.rabbitmq.port=1"})
class ElasticsearchIntegrationTest {

    private static final String ELASTICSEARCH_PASSWORD = "changeme";

    /**
     * Ready only when the cluster answers an authenticated health call with yellow
     * or green: the default wait (a log line) let the first calls get 503 while the
     * node was still starting.
     */
    @Container
    static final ElasticsearchContainer ELASTICSEARCH = new ElasticsearchContainer(
            DockerImageName.parse("docker.elastic.co/elasticsearch/elasticsearch:9.5.7"))
            .withEnv("xpack.security.http.ssl.enabled", "false")
            .withEnv("xpack.security.transport.ssl.enabled", "false").withPassword(ELASTICSEARCH_PASSWORD)
            .waitingFor(Wait.forHttp("/_cluster/health?wait_for_status=yellow&timeout=5s").forPort(9200)
                    .withBasicCredentials("elastic", ELASTICSEARCH_PASSWORD).forStatusCode(200)
                    .withStartupTimeout(Duration.ofMinutes(3)));

    @DynamicPropertySource
    static void elasticsearchProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.elasticsearch.uris", () -> "http://" + ELASTICSEARCH.getHttpHostAddress());
        registry.add("spring.elasticsearch.username", () -> "elastic");
        registry.add("spring.elasticsearch.password", () -> ELASTICSEARCH_PASSWORD);
    }

    @Autowired
    private ElasticsearchClient elasticsearchClient;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private SearchIndex searchIndex;

    @Autowired
    private TravelEventReader reader;

    @Test
    void shouldConnectToElasticsearch() throws Exception {
        assertThat(elasticsearchClient.ping().value()).isTrue();
    }

    /**
     * This context points Neo4j at a closed port (spring.neo4j.uri above): the
     * recommendations call answers 503, and search on the same replica still
     * answers 200 with the travel.
     */
    @Test
    void recommendationsAre503WhileNeo4jIsDownAndSearchStillWorks() throws Exception {
        searchIndex.ensureIndex();
        UUID id = UUID.randomUUID();
        searchIndex.saved(event(UUID.randomUUID(), id, 1, "Independent Elasticsearch", LocalDate.now().plusDays(20)));
        refresh();

        mvc.perform(get("/api/recommendations").with(traveler())).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail").value("Recommendations are temporarily unavailable."));
        mvc.perform(get("/api/search/travels").param("q", "Independent").with(traveler())).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].id").value(hasItem(id.toString())));
    }

    private static RequestPostProcessor traveler() {
        return jwt().jwt(token -> token.subject(UUID.randomUUID().toString()).claim("role", "TRAVELER"))
                .authorities(new SimpleGrantedAuthority("ROLE_TRAVELER"));
    }

    @Test
    void searchMatchesAnUnfinishedLastWordAndRanksFullWordsFirst() throws Exception {
        searchIndex.ensureIndex();
        LocalDate upcoming = LocalDate.now(ZoneOffset.UTC).plusDays(30);
        LocalDate past = LocalDate.now(ZoneOffset.UTC).minusDays(5);
        UUID fullWord = UUID.randomUUID();
        UUID prefixOnly = UUID.randomUUID();
        UUID pastTravel = UUID.randomUUID();
        searchIndex.saved(event(UUID.randomUUID(), fullWord, 1, "Sahara sunrise", upcoming));
        searchIndex.saved(event(UUID.randomUUID(), prefixOnly, 1, "Saharan nights", upcoming));
        searchIndex.saved(event(UUID.randomUUID(), pastTravel, 1, "Sahara sunset", past));
        refresh();

        List<UUID> unfinished = searchIndex.search("sah", 0, 20).content().stream().map(SearchTravel::id).toList();
        assertThat(unfinished).contains(fullWord, prefixOnly).doesNotContain(pastTravel);

        List<UUID> fullWords = searchIndex.search("sahara", 0, 20).content().stream().map(SearchTravel::id).toList();
        assertThat(fullWords).contains(fullWord, prefixOnly).doesNotContain(pastTravel);
        assertThat(fullWords.indexOf(fullWord)).isLessThan(fullWords.indexOf(prefixOnly));
    }

    @Test
    void searchesMappedTravelsAndIgnoresLowerVersions() throws Exception {
        searchIndex.ensureIndex();
        UUID travelId = UUID.randomUUID();
        LocalDate start = LocalDate.now(ZoneOffset.UTC).plusDays(30);
        searchIndex.saved(event(UUID.randomUUID(), travelId, 3, "Sahara sunrise update", start));
        searchIndex.saved(event(UUID.randomUUID(), travelId, 2, "Sahara sunrise old", start));
        refresh();

        // Only this travel: other tests also index Sahara travels in the same
        // container.
        List<SearchTravel> mine = searchIndex.search("Sahara", 0, 20).content().stream()
                .filter(travel -> travel.id().equals(travelId)).toList();
        assertThat(mine).hasSize(1);
        assertThat(mine.getFirst().title()).isEqualTo("Sahara sunrise update");
        assertThat(mine.getFirst().destinations()).containsExactly(new NamedValue("Merzouga"));
        assertThat(searchIndex.suggest("Sa")).extracting(Suggestion::text).contains("Sahara sunrise update");
    }

    @Test
    void tombstonePreventsLateSavedEventsFromRestoringTravel() throws Exception {
        searchIndex.ensureIndex();
        UUID travelId = UUID.randomUUID();
        LocalDate start = LocalDate.now(ZoneOffset.UTC).plusDays(30);
        searchIndex.saved(event(UUID.randomUUID(), travelId, 1, "Tombstoned Merzouga", start));
        refresh();
        assertThat(searchIndex.search("Tombstoned", 0, 20).content()).extracting(SearchTravel::id)
                .containsExactly(travelId);

        searchIndex.deleted(new TravelDeletedEvent(UUID.randomUUID(), travelId));
        // Late and even newer: deleted still wins.
        searchIndex.saved(event(UUID.randomUUID(), travelId, 2, "Tombstoned Merzouga late", start));
        refresh();

        assertThat(searchIndex.search("Tombstoned", 0, 20).content()).isEmpty();
    }

    @Test
    void eventBeforeTheIndexExistsGetsTheExplicitMapping() throws Exception {
        elasticsearchClient.indices().delete(d -> d.index(SearchIndex.INDEX).ignoreUnavailable(true));
        LocalDate start = LocalDate.now(ZoneOffset.UTC).plusDays(30);

        searchIndex.saved(event(UUID.randomUUID(), UUID.randomUUID(), 1, "Early Chefchaouen", start));

        Map<String, Property> properties = elasticsearchClient.indices().getMapping(m -> m.index(SearchIndex.INDEX))
                .get(SearchIndex.INDEX).mappings().properties();
        // A guessed (dynamic) mapping would add a "keyword" sub-field to the texts and
        // use the format
        // "strict_date_optional_time||epoch_millis" for the date.
        assertThat(properties.get("title").isText()).isTrue();
        assertThat(properties.get("title").text().fields()).isEmpty();
        assertThat(properties.get("destinations").object().properties().get("name").text().fields()).isEmpty();
        assertThat(properties.get("startDate").date().format()).isEqualTo("strict_date");
        refresh();
        assertThat(searchIndex.search("Chefchaouen", 0, 20).content()).hasSize(1);
    }

    @Test
    void readerIgnoresFieldsItDoesNotUse() throws Exception {
        searchIndex.ensureIndex();
        UUID travelId = UUID.randomUUID();
        String start = LocalDate.now(ZoneOffset.UTC).plusDays(30).toString();
        String end = LocalDate.now(ZoneOffset.UTC).plusDays(34).toString();
        reader.saved(("""
                {"eventId":"%s","occurredAt":"2026-12-23T09:00:00Z","travelId":"%s","version":1,
                 "title":"Reader Essaouira","description":null,"startDate":"%s","endDate":"%s",
                 "durationDays":5,"capacity":12,"price":499.00,"managerId":"%s",
                 "destinations":[{"name":"Essaouira"}],"activities":[],"accommodations":[],"transports":[]}
                """).formatted(UUID.randomUUID(), travelId, start, end, UUID.randomUUID())
                .getBytes(StandardCharsets.UTF_8));
        refresh();
        assertThat(searchIndex.search("Essaouira", 0, 20).content()).extracting(SearchTravel::id)
                .containsExactly(travelId);

        reader.deleted(("""
                {"eventId":"%s","travelId":"%s","occurredAt":"2026-12-23T09:00:00Z"}
                """).formatted(UUID.randomUUID(), travelId).getBytes(StandardCharsets.UTF_8));
        refresh();
        assertThat(searchIndex.search("Essaouira", 0, 20).content()).isEmpty();
    }

    private void refresh() throws Exception {
        elasticsearchClient.indices().refresh(r -> r.index(SearchIndex.INDEX));
    }

    private static TravelSavedEvent event(UUID eventId, UUID travelId, long version, String title, LocalDate start) {
        return new TravelSavedEvent(eventId, travelId, version, title, "Desert trip", start, start.plusDays(4), 5, 12,
                new BigDecimal("499.00"), UUID.randomUUID(), List.of(new NamedValue("Merzouga")), List.of(), List.of(),
                List.of());
    }
}
