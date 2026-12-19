package com.travelplan.discovery.observability;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationPredicate;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.client.ClientHttpRequest;
import org.springframework.http.client.observation.ClientRequestObservationContext;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.stereotype.Component;

/**
 * Keeps infrastructure traffic out of the traces (TP-32, ADR-023): health
 * checks ({@code /actuator/**}) and Eureka ({@code /eureka/**}), both the
 * requests this service answers and the calls its Eureka client makes. With
 * sampling 1.0 they would otherwise be most of what Tempo stores. Spring Boot
 * applies every {@link ObservationPredicate} bean to the observation registry.
 * Same class in every servlet service; the gateway has a WebFlux variant.
 */
@Component
class InfrastructureTrafficPredicate implements ObservationPredicate {

    private static final List<String> SKIPPED_PATHS = List.of("/actuator", "/eureka");

    @Override
    public boolean test(String name, Observation.Context context) {
        String path = pathOf(context);
        return path == null || !isInfrastructurePath(path);
    }

    /**
     * Path of an HTTP request this service answers or sends. Null (so the
     * observation is kept) for anything else, or when the context has no request to
     * read.
     */
    private static String pathOf(Observation.Context context) {
        if (context instanceof ServerRequestObservationContext server) {
            HttpServletRequest request = server.getCarrier();
            return request == null ? null : request.getRequestURI();
        }
        if (context instanceof ClientRequestObservationContext client) {
            ClientHttpRequest request = client.getCarrier();
            return request == null ? null : request.getURI().getPath();
        }
        return null;
    }

    private static boolean isInfrastructurePath(String path) {
        return SKIPPED_PATHS.stream().anyMatch(skipped -> path.equals(skipped) || path.startsWith(skipped + "/"));
    }
}
