package com.travelplan.catalog.recommendation;

import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class RecommendationController {
    private final RecommendationService service;

    RecommendationController(RecommendationService service) {
        this.service = service;
    }

    @GetMapping("/api/recommendations")
    List<Recommendation> recommendations(@AuthenticationPrincipal Jwt jwt) {
        return service.forUser(UUID.fromString(jwt.getSubject()));
    }
}
