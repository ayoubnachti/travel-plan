package com.travelplan.booking.messaging.outbox;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class OutboxEventClaimRepositoryImpl implements OutboxEventClaimRepository {

    private final NamedParameterJdbcTemplate jdbcTemplate;

    public OutboxEventClaimRepositoryImpl(NamedParameterJdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public List<UUID> claimPendingEventIds(String workerId, Instant now, Instant lockedUntil, int batchSize) {
        String sql = """
                WITH events_to_claim AS (
                    SELECT id
                    FROM outbox_events
                    WHERE published_at IS NULL
                      AND (locked_until IS NULL OR locked_until < :now)
                    ORDER BY created_at ASC, id ASC
                    LIMIT :batchSize
                    FOR UPDATE SKIP LOCKED
                )
                UPDATE outbox_events event
                SET claimed_by = :workerId,
                    locked_until = :lockedUntil
                FROM events_to_claim
                WHERE event.id = events_to_claim.id
                RETURNING event.id
                """;

        Map<String, Object> parameters = Map.of("workerId", workerId, "now", Timestamp.from(now), "lockedUntil",
                Timestamp.from(lockedUntil), "batchSize", batchSize);

        return jdbcTemplate.query(sql, parameters, (resultSet, rowNum) -> resultSet.getObject("id", UUID.class));
    }
}
