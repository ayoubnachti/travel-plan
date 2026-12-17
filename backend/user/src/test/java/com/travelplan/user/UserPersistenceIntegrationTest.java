package com.travelplan.user;

import static org.assertj.core.api.Assertions.assertThat;

import com.travelplan.user.messaging.outbox.OutboxEventRepository;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Full context against a real PostgreSQL (same image as Compose): Flyway runs,
 * Hibernate validates the schema, and the outbox claim
 * ({@code FOR UPDATE SKIP LOCKED}) runs for real. Vault, Eureka and the relay
 * are off; the JWT keypair and the ADMIN login that Vault would give are made
 * here. No RabbitMQ: nothing connects to it while the relay is off.
 */
@SpringBootTest(properties = {"eureka.client.register-with-eureka=false", "eureka.client.fetch-registry=false",
        "spring.cloud.vault.enabled=false", "spring.config.on-not-found=ignore",
        "travelplan.outbox.relay.enabled=false", "travelplan.admin.username=admin",
        "travelplan.admin.password=test-admin-password"})
@Testcontainers
class UserPersistenceIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7");

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) throws NoSuchAlgorithmException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair keys = generator.generateKeyPair();
        registry.add("travelplan.jwt.private-key", () -> pem("PRIVATE KEY", keys.getPrivate().getEncoded()));
        registry.add("travelplan.jwt.public-key", () -> pem("PUBLIC KEY", keys.getPublic().getEncoded()));
    }

    private static String pem(String type, byte[] der) {
        String body = Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(der);
        return "-----BEGIN " + type + "-----\n" + body + "\n-----END " + type + "-----\n";
    }

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private OutboxEventRepository outbox;

    @Test
    void flywayCreatesTheUserTablesAndTheOutbox() {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE success", Integer.class))
                .isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public'"
                + " AND table_name IN ('users', 'refresh_tokens', 'outbox_events')", Integer.class)).isEqualTo(3);
    }

    @Test
    void aClaimedRowCantBeClaimedAgainUntilTheClaimExpires() {
        UUID eventId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        jdbc.update("INSERT INTO outbox_events (id, aggregate_id, event_type, payload) VALUES (?, ?, ?, ?::jsonb)",
                eventId, userId, "user.deleted", "{\"eventId\":\"%s\",\"userId\":\"%s\"}".formatted(eventId, userId));
        Instant now = Instant.now();
        Instant lockedUntil = now.plusSeconds(60);

        List<UUID> first = outbox.claimPendingEventIds("worker-1", now, lockedUntil, 20);
        List<UUID> second = outbox.claimPendingEventIds("worker-2", now.plusSeconds(10), now.plusSeconds(70), 20);
        List<UUID> afterExpiry = outbox.claimPendingEventIds("worker-2", lockedUntil.plusSeconds(1),
                lockedUntil.plusSeconds(61), 20);

        assertThat(first).containsExactly(eventId);
        assertThat(second).isEmpty();
        assertThat(afterExpiry).containsExactly(eventId);
    }
}
