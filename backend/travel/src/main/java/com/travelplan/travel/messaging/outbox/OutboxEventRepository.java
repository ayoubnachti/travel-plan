package com.travelplan.travel.messaging.outbox;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.transaction.annotation.Transactional;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID>, OutboxEventClaimRepository {

    @Transactional(readOnly = true)
        @Query("""
                        SELECT event
                        FROM OutboxEvent event
                        WHERE event.claimedBy = :workerId
                          AND event.publishedAt IS NULL
                          AND event.lockedUntil > :now
                        ORDER BY event.createdAt ASC, event.id ASC
                        """)
        List<OutboxEvent> findClaimedEvents(@Param("workerId") String workerId, @Param("now") Instant now);

        @Modifying
        @Query("""
                        UPDATE OutboxEvent event
                        SET event.publishedAt = :publishedAt,
                            event.claimedBy = null,
                            event.lockedUntil = null
                        WHERE event.id = :eventId
                          AND event.claimedBy = :workerId
                          AND event.publishedAt IS NULL
                          AND event.lockedUntil > :now
                        """)
        int markPublishedIfClaimed(@Param("eventId") UUID eventId, @Param("workerId") String workerId,
                        @Param("now") Instant now, @Param("publishedAt") Instant publishedAt);

}