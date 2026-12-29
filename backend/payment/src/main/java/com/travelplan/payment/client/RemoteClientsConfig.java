package com.travelplan.payment.client;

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
 * Client for the travel service (same pattern as booking): a Spring HTTP
 * Service Client on a load-balanced RestClient. {@code http://travel} goes to
 * one live replica found in Eureka. Every call carries the caller's token.
 * Short timeouts: the gateway gives up after 5 s (ADR-020) and the request also
 * calls PayPal.
 * <p>
 * Only for our own services. PayPal has its own RestClient
 * (paypal/PayPalConfig): this builder would send the user's token to PayPal.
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
     * <li>Sends the caller's token on: travel checks it too (ADR-013).</li>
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
