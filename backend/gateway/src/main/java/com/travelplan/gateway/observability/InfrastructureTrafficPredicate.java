package com.travelplan.gateway.observability;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationPredicate;
import java.util.List;
import org.springframework.http.client.ClientHttpRequest;
import org.springframework.http.client.observation.ClientRequestObservationContext;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.observation.ServerRequestObservationContext;
import org.springframework.stereotype.Component;

/**
 * Keeps infrastructure traffic out of the traces (TP-32, ADR-023): health
 * checks ({@code /actuator/**}) and Eureka ({@code /eureka/**}), both the
 * requests the gateway answers and the calls its Eureka client makes
 * (RestClient). With sampling 1.0 they would otherwise be most of what Tempo
 * stores. Spring Boot applies every {@link ObservationPredicate} bean to the
 * observation registry. WebFlux variant of the class in the servlet services.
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
     * Path of an HTTP request the gateway answers or sends. Null (so the
     * observation is kept) for anything else, or when the context has no request to
     * read.
     */
    private static String pathOf(Observation.Context context) {
        if (context instanceof ServerRequestObservationContext server) {
            ServerHttpRequest request = server.getCarrier();
            return request == null ? null : request.getPath().value();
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
