package com.travelplan.booking.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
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
     * ignored. {@code price} is new in L4: until then it is missing (null).
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record TravelInfo(UUID id, String title, LocalDate startDate, LocalDate endDate, int capacity, UUID managerId,
            long version, BigDecimal price) {

        /** 0 while travel does not send a price yet (before L4): free. */
        public BigDecimal priceOrZero() {
            return price == null ? BigDecimal.ZERO : price;
        }
    }
}
