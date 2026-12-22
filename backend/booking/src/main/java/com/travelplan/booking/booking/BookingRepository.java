package com.travelplan.booking.booking;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * "Active" means {@code PENDING} or {@code CONFIRMED}: the booking takes a
 * place (docs/contracts.md section 4).
 */
public interface BookingRepository extends JpaRepository<Booking, UUID> {

    /**
     * Same rule as the partial unique index
     * {@code bookings_active_travel_user_key}.
     */
    @Query("""
            select count(b) > 0 from Booking b where b.travelId = :travelId and b.userId = :userId
            and b.status in (com.travelplan.booking.booking.BookingStatus.PENDING,
                             com.travelplan.booking.booking.BookingStatus.CONFIRMED)""")
    boolean existsActive(@Param("travelId") UUID travelId, @Param("userId") UUID userId);

    /** The subscriber list: the travel's active bookings, oldest first. */
    @Query("""
            select b from Booking b where b.travelId = :travelId
            and b.status in (com.travelplan.booking.booking.BookingStatus.PENDING,
                             com.travelplan.booking.booking.BookingStatus.CONFIRMED)
            order by b.createdAt asc""")
    List<Booking> findActiveByTravelId(@Param("travelId") UUID travelId);

    /** For {@code travel} before it deletes a travel. 0 for an unknown travel. */
    @Query("""
            select count(b) from Booking b where b.travelId = :travelId
            and b.status in (com.travelplan.booking.booking.BookingStatus.PENDING,
                             com.travelplan.booking.booking.BookingStatus.CONFIRMED)""")
    long countActiveByTravelId(@Param("travelId") UUID travelId);

    /**
     * Cancels the booking only if it is still active. Call it with the travel's
     * seats row locked.
     *
     * @return 1 if this call cancelled it, 0 if it was already cancelled or gone
     */
    @Modifying
    @Query("""
            update Booking b set b.status = com.travelplan.booking.booking.BookingStatus.CANCELLED,
                b.cancelledAt = :now
            where b.id = :id and b.status in (com.travelplan.booking.booking.BookingStatus.PENDING,
                                              com.travelplan.booking.booking.BookingStatus.CONFIRMED)""")
    int cancelNow(@Param("id") UUID id, @Param("now") Instant now);

    /**
     * Deletes all the travel's bookings. The {@code travel.deleted} consumer calls
     * it with the seats row locked, before deleting that row (the foreign key no
     * longer cascades, Flyway V2).
     *
     * @return the number of bookings deleted
     */
    @Modifying
    @Query("delete from Booking b where b.travelId = :travelId")
    int deleteByTravelIdNow(@Param("travelId") UUID travelId);

    /**
     * The travels this user has an active booking on, sorted: the
     * {@code user.deleted} consumer locks their seats rows in this order, so two
     * consumers never wait on each other (TP-16). Active only: a cancelled booking
     * has no place to give back.
     */
    @Query("""
            select distinct b.travelId from Booking b where b.userId = :userId
            and b.status in (com.travelplan.booking.booking.BookingStatus.PENDING,
                             com.travelplan.booking.booking.BookingStatus.CONFIRMED)
            order by b.travelId""")
    List<UUID> findTravelIdsOfUser(@Param("userId") UUID userId);

    /**
     * Deletes the user's active booking on this travel. At most one row: the
     * partial unique index allows one active booking per user and travel, so the
     * caller gives back at most one place. Until TP-103 step 3, which keeps the
     * bookings.
     *
     * @return 1 if the booking was deleted, 0 if there was none
     */
    @Modifying
    @Query("""
            delete from Booking b where b.travelId = :travelId and b.userId = :userId
            and b.status in (com.travelplan.booking.booking.BookingStatus.PENDING,
                             com.travelplan.booking.booking.BookingStatus.CONFIRMED)""")
    int deleteOfUserNow(@Param("travelId") UUID travelId, @Param("userId") UUID userId);
}
