package com.travelplan.booking.booking;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * The details of a travel that booking keeps in {@code travel_copies} (Flyway
 * V2), for reads only: My trips and the statistics. The booking rules read the
 * travel from the travel service instead.
 */
public record TravelCopy(UUID travelId, long version, String title, LocalDate startDate, LocalDate endDate,
        BigDecimal price, int capacity, UUID managerId) {
}
