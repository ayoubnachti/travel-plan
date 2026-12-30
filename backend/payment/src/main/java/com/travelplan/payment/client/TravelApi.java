package com.travelplan.payment.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.service.annotation.GetExchange;

/**
 * The travel service's API, as much as payment uses (Spring HTTP Service
 * Client). Same pattern as booking's TravelApi: services share no code.
 */
public interface TravelApi {

    @GetExchange("/api/travels/{id}")
    TravelInfo get(@PathVariable UUID id);

    /**
     * The fields payment needs from travel's TravelResponse. Other fields are
     * ignored.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record TravelInfo(UUID id, LocalDate startDate, BigDecimal price) {

        /** A missing price counts as free, like in booking. */
        public BigDecimal priceOrZero() {
            return price == null ? BigDecimal.ZERO : price;
        }
    }
}
