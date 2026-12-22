package com.travelplan.catalog;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Search (Elasticsearch, L6) and recommendations (Neo4j, L9). Holds copies
 * only: PostgreSQL in the other services is the truth, and the copies arrive as
 * events (docs/contracts.md, section 7).
 */
@SpringBootApplication
public class CatalogApplication {

    public static void main(String[] args) {
        SpringApplication.run(CatalogApplication.class, args);
    }
}
