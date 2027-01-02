package com.travelplan.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;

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
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Full context against a real PostgreSQL (same image as Compose): Flyway runs,
 * Hibernate validates the schema, and the outbox claim
 * ({@code FOR UPDATE SKIP LOCKED}) runs for real. Vault, Eureka and the relay
 * are off; the JWT keypair and the ADMIN login that Vault would give are made
 * here. No RabbitMQ: nothing connects to it while the relay is off.
 * <p>
 * TP-110: SQL injection payloads in login, a text field and a filter, sent
 * through the real HTTP layer to the real database; and
 * {@code DELETE /api/users/me} deleting the row and writing the
 * {@code user.deleted} outbox row together.
 */
@SpringBootTest(properties = {"eureka.client.register-with-eureka=false", "eureka.client.fetch-registry=false",
        "spring.cloud.vault.enabled=false", "spring.config.on-not-found=ignore",
        "travelplan.outbox.relay.enabled=false", "travelplan.admin.username=admin",
        "travelplan.admin.password=test-admin-password"})
@Testcontainers
@AutoConfigureMockMvc
class UserPersistenceIntegrationTest {

    private static final String[] SQL_PAYLOADS = {"' OR '1'='1", "admin' --", "'; DROP TABLE users; --"};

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

    @Autowired
    private MockMvc mvc;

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

    // --- TP-110: SQL injection proof

    @Test
    void sqlInjectionInLoginIsJustAWrongLogin() throws Exception {
        for (String payload : SQL_PAYLOADS) {
            login(payload, payload).andExpect(status().isUnauthorized())
                    .andExpect(header().string("Content-Type", containsString("application/problem+json")));
            login("admin", payload).andExpect(status().isUnauthorized());
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE username = 'admin'", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void sqlInjectionInATextFieldIsStoredAsPlainText() throws Exception {
        String payload = "'; DROP TABLE users; --";
        int before = countUsers();

        signUp("sqltext", payload).andExpect(status().isCreated());

        assertThat(jdbc.queryForObject("SELECT full_name FROM users WHERE username = 'sqltext'", String.class))
                .isEqualTo(payload);
        assertThat(countUsers()).isEqualTo(before + 1);
    }

    @Test
    void sqlInjectionInAFilterIs400AndReturnsNoExtraRows() throws Exception {
        String admin = "Bearer " + accessToken(login("admin", "test-admin-password"));
        signUp("sqlfilter", "Filter Check").andExpect(status().isCreated());

        for (String payload : SQL_PAYLOADS) {
            mvc.perform(get("/api/users").param("role", payload).header("Authorization", admin))
                    .andExpect(status().isBadRequest());
            mvc.perform(get("/api/users/names").param("ids", payload).header("Authorization", admin))
                    .andExpect(status().isBadRequest());
        }
        int admins = jdbc.queryForObject("SELECT count(*) FROM users WHERE role = 'ADMIN'", Integer.class);
        mvc.perform(get("/api/users").param("role", "ADMIN").header("Authorization", admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(admins))
                .andExpect(jsonPath("$.content[?(@.role != 'ADMIN')]").isEmpty());
    }

    // --- TP-110: delete my own account

    @Test
    void deletingMyOwnAccountDeletesTheRowAndWritesUserDeleted() throws Exception {
        String token = "Bearer " + accessToken(signUp("leaving", "Leaving Soon"));
        UUID id = UUID
                .fromString(jdbc.queryForObject("SELECT id::text FROM users WHERE username = 'leaving'", String.class));

        mvc.perform(delete("/api/users/me").header("Authorization", token)).andExpect(status().isNoContent())
                .andExpect(header().string("Set-Cookie", containsString("Max-Age=0")));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE id = ?", Integer.class, id)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE user_id = ?", Integer.class, id))
                .isZero();
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE aggregate_id = ? AND event_type = 'user.deleted'",
                Integer.class, id)).isEqualTo(1);
        // The access token still works until it expires (known limit), but the account
        // is gone.
        mvc.perform(delete("/api/users/me").header("Authorization", token)).andExpect(status().isNotFound());
        // Leaves no unsent row behind: the claim test above expects only its own.
        jdbc.update("DELETE FROM outbox_events WHERE aggregate_id = ?", id);
    }

    private ResultActions login(String username, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json("username", username, "password", password)));
    }

    private ResultActions signUp(String username, String fullName) throws Exception {
        return mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(json("username",
                username, "email", username + "@example.com", "fullName", fullName, "password", "long-enough-pass")));
    }

    private static String accessToken(ResultActions result) throws Exception {
        return JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.accessToken");
    }

    /**
     * The payloads have no double quote or backslash, so plain quoting is enough.
     */
    private static String json(String... pairs) {
        StringBuilder body = new StringBuilder("{");
        for (int i = 0; i < pairs.length; i += 2) {
            body.append(i == 0 ? "" : ",").append('"').append(pairs[i]).append("\":\"").append(pairs[i + 1])
                    .append('"');
        }
        return body.append('}').toString();
    }

    private int countUsers() {
        return jdbc.queryForObject("SELECT count(*) FROM users", Integer.class);
    }
}
