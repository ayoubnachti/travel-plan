package com.travelplan.user.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;

/**
 * The travel service's API, as much as user needs (Spring HTTP Service Client):
 * does a TRAVEL_MANAGER still manage travels (ADR-015, TP-16)?
 */
public interface TravelApi {

    @GetExchange("/api/travels")
    List<TravelRef> byManager(@RequestParam UUID managerId);

    /** Only the id: user just counts them. Other fields are ignored. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record TravelRef(UUID id) {
    }
}
