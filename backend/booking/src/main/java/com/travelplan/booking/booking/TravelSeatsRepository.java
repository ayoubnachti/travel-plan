package com.travelplan.booking.booking;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TravelSeatsRepository extends JpaRepository<TravelSeats, UUID> {

    /**
     * Creates the travel's row on its first booking.
     * {@code ON CONFLICT DO NOTHING}: two first bookings at the same time don't
     * fail on the primary key.
     */
    @Modifying
    @Query(value = "INSERT INTO travel_seats (travel_id, booked) VALUES (:travelId, 0) ON CONFLICT (travel_id) DO NOTHING", nativeQuery = true)
    void insertIfMissing(@Param("travelId") UUID travelId);

    /**
     * {@code SELECT ... FOR UPDATE}: other bookings of the same travel wait until
     * this transaction ends (ADR-007).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from TravelSeats s where s.travelId = :travelId")
    Optional<TravelSeats> findByIdForUpdate(@Param("travelId") UUID travelId);

    /**
     * Deletes the row. Fails while the travel still has bookings: the foreign key
     * has no cascade (Flyway V2), so delete them first.
     */
    @Modifying
    @Query("delete from TravelSeats s where s.travelId = :travelId")
    int deleteNow(@Param("travelId") UUID travelId);
}
