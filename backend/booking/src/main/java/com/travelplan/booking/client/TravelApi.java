package com.travelplan.booking.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.service.annotation.GetExchange;

/**
 * The travel service's API, as much as booking uses (Spring HTTP Service
 * Client).
 */
public interface TravelApi {

    @GetExchange("/api/travels/{id}")
    TravelInfo get(@PathVariable UUID id);

    /**
     * The fields booking needs from travel's TravelResponse. Other fields are
     * ignored.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record TravelInfo(UUID id, LocalDate startDate, int capacity) {
    }
}
