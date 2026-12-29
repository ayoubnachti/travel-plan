package com.travelplan.catalog.recommendation;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
class RecommendationService {
    private final GraphIndex graph;
    private final Clock clock;

    RecommendationService(GraphIndex graph, Clock clock) {
        this.graph = graph;
        this.clock = clock;
    }

    List<Recommendation> forUser(UUID userId) {
        try {
            return graph.recommendations(userId, LocalDate.now(clock));
        } catch (Exception exception) {
            throw new RecommendationUnavailableException(exception);
        }
    }
}
