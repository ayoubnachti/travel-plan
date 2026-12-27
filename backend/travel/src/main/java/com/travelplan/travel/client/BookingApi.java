package com.travelplan.travel.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.UUID;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;

/**
 * The booking service's API, as much as travel uses (Spring HTTP Service
 * Client): how many active bookings a travel has, asked before a delete
 * (docs/contracts.md section 4, {@code GET /internal/bookings/active}).
 */
public interface BookingApi {

    /**
     * @return the answer, or {@code null} when booking sent an empty body. The
     *         caller treats both {@code null} cases as "unknown".
     */
    @GetExchange("/internal/bookings/active")
    ActiveCount active(@RequestParam UUID travelId);

    /**
     * {@code {"active": 3}}. Boxed on purpose: an answer without {@code active}
     * stays {@code null} (unknown) instead of being read as 0, which would let the
     * delete go through.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record ActiveCount(Integer active) {
    }
}
