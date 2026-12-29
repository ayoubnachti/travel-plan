package com.travelplan.booking.messaging.outbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.ColumnTransformer;

@Entity
@Table(name = "outbox_events")
public class OutboxEvent {

    @Id
    private UUID id;

    @Column(name = "aggregate_id", nullable = false)
    private UUID aggregateId;

    @Column(name = "event_type", nullable = false, length = 100)
    private String eventType;

    @Column(nullable = false, columnDefinition = "jsonb")
    @ColumnTransformer(write = "?::jsonb")
    private String payload;

    @Column(length = 512)
    private String traceparent;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "claimed_by", length = 100)
    private String claimedBy;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    public String getClaimedBy() {
        return claimedBy;
    }

    public Instant getLockedUntil() {
        return lockedUntil;
    }

    public void claim(String workerId, Instant lockedUntil) {
        this.claimedBy = workerId;
        this.lockedUntil = lockedUntil;
    }

    public void markPublished(Instant publishedAt) {
        this.publishedAt = publishedAt;
        this.claimedBy = null;
        this.lockedUntil = null;
    }

    protected OutboxEvent() {
        // Required by JPA.
    }

    public OutboxEvent(UUID id, UUID aggregateId, String eventType, String payload, String traceparent) {
        this.id = id;
        this.aggregateId = aggregateId;
        this.eventType = eventType;
        this.payload = payload;
        this.traceparent = traceparent;
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getAggregateId() {
        return aggregateId;
    }

    public String getEventType() {
        return eventType;
    }

    public String getPayload() {
        return payload;
    }

    public String getTraceparent() {
        return traceparent;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }
}
