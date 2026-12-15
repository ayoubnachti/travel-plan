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
}
