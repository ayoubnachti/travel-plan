package com.travelplan.travel.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.service.annotation.GetExchange;

/**
 * The user service's API, as much as travel uses (Spring HTTP Service Client):
 * is a manager id really a TRAVEL_MANAGER (ADR-015, TP-16)?
 */
public interface UserApi {

    @GetExchange("/api/users/{id}")
    UserInfo get(@PathVariable UUID id);

    /**
     * The fields travel needs from user's UserResponse. Other fields are ignored.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record UserInfo(UUID id, String role) {

        public boolean isTravelManager() {
            return "TRAVEL_MANAGER".equals(role);
        }
    }
}
