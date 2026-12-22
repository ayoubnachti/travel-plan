package com.travelplan.booking.booking;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Places taken on one travel (ADR-007). Table {@code travel_seats}, Flyway V1.
 * The row is locked while a traveler is added, so the count can't go over the
 * travel's capacity. No setters: {@code booked} changes only through
 * {@link #tryBook(int)}, {@link #release()} and {@link #releaseAll()}. The row
 * is never deleted: a deleted travel keeps it, with 0 booked.
 */
@Entity
@Table(name = "travel_seats")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED) // for JPA
public class TravelSeats {

    @Id
    @Column(name = "travel_id")
    private UUID travelId;

    @Column(nullable = false)
    private int booked;

    public TravelSeats(UUID travelId) {
        this.travelId = travelId;
        this.booked = 0;
    }

    /**
     * Takes one place if one is left. Call it on a locked row only.
     *
     * @return false when the travel is full
     */
    public boolean tryBook(int capacity) {
        if (booked >= capacity) {
            return false;
        }
        booked++;
        return true;
    }

    /** Gives one place back. Call it on a locked row only. */
    public void release() {
        if (booked > 0) {
            booked--;
        }
    }

    /**
     * Gives every place back: the travel was deleted and its bookings cancelled.
     * Call it on a locked row only.
     */
    public void releaseAll() {
        booked = 0;
    }
}
