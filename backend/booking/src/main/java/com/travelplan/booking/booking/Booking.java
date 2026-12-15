package com.travelplan.booking.booking;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * One traveler on one travel (ADR-002). Table {@code bookings}, Flyway V1.
 * {@code travelId} and {@code userId} are ids owned by the travel and user
 * services. No setters: a booking never changes, it is only created or deleted.
 */
@Entity
@Table(name = "bookings")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED) // for JPA
public class Booking {

    @Id
    private UUID id;

    @Column(name = "travel_id", nullable = false, updatable = false)
    private UUID travelId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public Booking(UUID travelId, UUID userId) {
        this.id = UUID.randomUUID();
        this.travelId = travelId;
        this.userId = userId;
        this.createdAt = Instant.now();
    }
}
