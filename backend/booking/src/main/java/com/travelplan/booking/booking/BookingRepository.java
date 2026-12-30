package com.travelplan.booking.booking;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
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

    List<Booking> findAllByStatus(BookingStatus status);

    List<Booking> findAllByStatusAndUserIdIsNotNull(BookingStatus status);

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
     * Cancels every active booking of the travel. The {@code travel.deleted}
     * consumer calls it with the seats row locked. No {@code clearAutomatically}:
     * the locked {@link TravelSeats} row must stay managed, or its change to
     * {@code booked} would be lost.
     *
     * @return the number of bookings this call cancelled
     */
    @Modifying
    @Query("""
            update Booking b set b.status = com.travelplan.booking.booking.BookingStatus.CANCELLED,
                b.cancelledAt = :now
            where b.travelId = :travelId and b.status in (com.travelplan.booking.booking.BookingStatus.PENDING,
                                                          com.travelplan.booking.booking.BookingStatus.CONFIRMED)""")
    int cancelActiveOfTravelNow(@Param("travelId") UUID travelId, @Param("now") Instant now);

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
     * Cancels the user's active booking on this travel, with the seats row locked.
     * At most one row: the partial unique index allows one active booking per user
     * and travel, so the caller gives back at most one place. No
     * {@code clearAutomatically}, as above.
     *
     * @return 1 if this call cancelled it, 0 if there was none
     */
    @Modifying
    @Query("""
            update Booking b set b.status = com.travelplan.booking.booking.BookingStatus.CANCELLED,
                b.cancelledAt = :now
            where b.travelId = :travelId and b.userId = :userId
            and b.status in (com.travelplan.booking.booking.BookingStatus.PENDING,
                             com.travelplan.booking.booking.BookingStatus.CONFIRMED)""")
    int cancelActiveOfUserNow(@Param("travelId") UUID travelId, @Param("userId") UUID userId,
            @Param("now") Instant now);

    /**
     * {@code user.deleted}: all the user's bookings, cancelled ones included, lose
     * their user. They stay for the travel's history (trips, ratings, income).
     *
     * @return the number of bookings changed
     */
    @Modifying
    @Query("update Booking b set b.userId = null where b.userId = :userId")
    int removeUserNow(@Param("userId") UUID userId);

    /** The booking this payment pays for, whatever its status (unique). */
    Optional<Booking> findByPaymentId(UUID paymentId);

    /**
     * L7: the capture is done. Confirms the booking only if it is still
     * {@code PENDING}. Call it with the travel's seats row locked.
     *
     * @return 1 if this call confirmed it, 0 if it is no longer {@code PENDING}
     */
    @Modifying
    @Query("""
            update Booking b set b.status = com.travelplan.booking.booking.BookingStatus.CONFIRMED,
                b.amountPaid = :amountPaid, b.paidWith = :paidWith
            where b.id = :id and b.status = com.travelplan.booking.booking.BookingStatus.PENDING""")
    int confirmPendingNow(@Param("id") UUID id, @Param("amountPaid") BigDecimal amountPaid,
            @Param("paidWith") PaidWith paidWith);

    /**
     * L7: the payment was refused or is not possible. Deletes the booking only if
     * it is still {@code PENDING}: no booking is left (docs/contracts.md section
     * 4). Call it with the travel's seats row locked.
     *
     * @return 1 if this call deleted it, 0 if it is no longer {@code PENDING}
     */
    @Modifying
    @Query("""
            delete from Booking b
            where b.id = :id and b.status = com.travelplan.booking.booking.BookingStatus.PENDING""")
    int deletePendingNow(@Param("id") UUID id);
}
