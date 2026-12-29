package com.travelplan.booking.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.UUID;
import java.util.List;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;

/**
 * The user service's API, as much as booking uses (Spring HTTP Service Client).
 */
public interface UserApi {

    @GetExchange("/api/users/names")
    List<UserName> names(@RequestParam("ids") List<UUID> ids);

    @GetExchange("/api/users/{id}")
    UserInfo get(@PathVariable UUID id);

    /**
     * The fields booking needs from user's UserResponse. Other fields are ignored.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record UserInfo(UUID id, String role) {

        public boolean isTraveler() {
            return "TRAVELER".equals(role);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record UserName(UUID id, String fullName, String role) {
    }
}
