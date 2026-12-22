package com.travelplan.booking.booking;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface BookingRepository extends JpaRepository<Booking, UUID> {

    boolean existsByTravelIdAndUserId(UUID travelId, UUID userId);

    long countByTravelId(UUID travelId);

    List<Booking> findByTravelIdOrderByCreatedAtAsc(UUID travelId);

    /** @return 1 if the row was deleted, 0 if another request deleted it first */
    @Modifying
    @Query("delete from Booking b where b.id = :id")
    int deleteNow(@Param("id") UUID id);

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
     * The travels this user is booked on, sorted: the {@code user.deleted} consumer
     * locks their seats rows in this order, so two consumers never wait on each
     * other (TP-16).
     */
    @Query("select distinct b.travelId from Booking b where b.userId = :userId order by b.travelId")
    List<UUID> findTravelIdsOfUser(@Param("userId") UUID userId);

    /** @return 1 if the booking was deleted, 0 if it was already gone */
    @Modifying
    @Query("delete from Booking b where b.travelId = :travelId and b.userId = :userId")
    int deleteOfUserNow(@Param("travelId") UUID travelId, @Param("userId") UUID userId);
}
