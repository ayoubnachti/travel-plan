package com.travelplan.booking.client;

import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.loadbalancer.LoadBalanced;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Clients for the travel and user services: Spring HTTP Service Clients (an
 * interface per service, like Feign) on a load-balanced RestClient. A URL like
 * {@code http://travel} goes to one live replica found in Eureka. Every call
 * carries the caller's token. Short timeouts: the gateway gives up after 5 s
 * (ADR-020) and booking makes two calls per request.
 */
@Configuration(proxyBeanMethods = false)
class RemoteClientsConfig {

    @Bean
    @LoadBalanced
    RestClient.Builder loadBalancedRestClientBuilder() {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(http);
        requests.setReadTimeout(Duration.ofSeconds(2));
        return RestClient.builder().requestFactory(requests).requestInterceptor(forwardTokenAndWrapFailures());
    }

    /**
     * Runs before the load balancer's interceptor (registered first), so the URL
     * host is still the service name.
     * <ul>
     * <li>Sends the caller's token on: travel and user are ADMIN-only too
     * (ADR-013). Known limit (docs/auth.md): booking has no service identity of its
     * own.</li>
     * <li>No answer at all (connection refused, timeout, no live replica in Eureka)
     * becomes {@link DependencyUnavailableException} → 503.</li>
     * </ul>
     */
    static ClientHttpRequestInterceptor forwardTokenAndWrapFailures() {
        return (request, body, execution) -> {
            if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken jwt) {
                request.getHeaders().setBearerAuth(jwt.getToken().getTokenValue());
            }
            try {
                return execution.execute(request, body);
            } catch (IOException | IllegalStateException e) {
                // IllegalStateException: the load balancer found no live replica.
                throw new DependencyUnavailableException(request.getURI().getHost(), e);
            }
        };
    }

    @Bean
    TravelApi travelApi(@LoadBalanced RestClient.Builder builder,
            @Value("${travelplan.clients.travel-url:http://travel}") String url) {
        return client(builder, url, "travel", TravelApi.class);
    }

    @Bean
    UserApi userApi(@LoadBalanced RestClient.Builder builder,
            @Value("${travelplan.clients.user-url:http://user}") String url) {
        return client(builder, url, "user", UserApi.class);
    }

    /** 404 → {@link RemoteNotFoundException}; any other error status → 503. */
    static <T> T client(RestClient.Builder builder, String url, String service, Class<T> api) {
        RestClient http = builder.clone().baseUrl(url)
                .defaultStatusHandler(HttpStatusCode::isError, (request, response) -> {
                    if (response.getStatusCode().isSameCodeAs(HttpStatus.NOT_FOUND)) {
                        List<String> path = UriComponentsBuilder.fromUri(request.getURI()).build().getPathSegments();
                        throw new RemoteNotFoundException(service, path.getLast());
                    }
                    throw new DependencyUnavailableException(service, null);
                }).build();
        return HttpServiceProxyFactory.builderFor(RestClientAdapter.create(http)).build().createClient(api);
    }
}
