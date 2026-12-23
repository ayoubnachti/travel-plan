package com.travelplan.catalog;

import static org.assertj.core.api.Assertions.assertThat;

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

    @Test
    void shouldConnectToElasticsearch() throws Exception {
        assertThat(elasticsearchClient.ping().value()).isTrue();
    }
}