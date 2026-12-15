package com.travelplan.booking.event;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProcessedEventRepository extends JpaRepository<ProcessedEvent, UUID> {

    /**
     * @return 1 the first time, 0 if the event was already handled. Two replicas
     *         with the same event: the second waits for the first's commit, then
     *         gets 0.
     */
    @Modifying
    @Query(value = "INSERT INTO processed_events (event_id, processed_at) VALUES (:eventId, now()) ON CONFLICT (event_id) DO NOTHING", nativeQuery = true)
    int insertIfNew(@Param("eventId") UUID eventId);
}
