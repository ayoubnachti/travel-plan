package com.travelplan.booking.booking;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TravelSeatsRepository extends JpaRepository<TravelSeats, UUID> {
}
