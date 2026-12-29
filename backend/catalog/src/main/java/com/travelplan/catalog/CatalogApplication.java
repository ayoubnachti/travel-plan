package com.travelplan.catalog;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Search (Elasticsearch, L6) and recommendations (Neo4j, L9). Holds copies
 * only: PostgreSQL in the other services is the truth, and the copies arrive as
 * events (docs/contracts.md, section 7).
 */
@SpringBootApplication
@EnableScheduling
public class CatalogApplication {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    public static void main(String[] args) {
        SpringApplication.run(CatalogApplication.class, args);
    }
}
