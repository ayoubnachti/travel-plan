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
 * Clients for the travel, user and payment services on a load-balanced
 * RestClient. travel and user: Spring HTTP Service Clients (an interface per
 * service, like Feign). payment: {@link PaymentApi}, which never throws. A URL
 * like {@code http://travel} goes to one live replica found in Eureka. Every
 * call carries the caller's token.
 * <p>
 * Timeouts: the gateway gives up after 5 s (ADR-020). travel and user: 1 s
 * connect, 2 s read. payment: 1 s connect, 4 s read, because a capture took 2.2
 * s in the PayPal sandbox and payment itself waits up to 3 s for PayPal. A paid
 * subscribe calls travel, then payment: if both are slow, the gateway can
 * answer 504 while booking still finishes the work (docs/booking-api.md, known
 * limits).
 */
@Configuration(proxyBeanMethods = false)
class RemoteClientsConfig {

    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(1);
    static final Duration READ_TIMEOUT = Duration.ofSeconds(2);
    static final Duration PAYMENT_READ_TIMEOUT = Duration.ofSeconds(4);

    @Bean
    @LoadBalanced
    RestClient.Builder loadBalancedRestClientBuilder() {
        return RestClient.builder().requestFactory(requestFactory(READ_TIMEOUT))
                .requestInterceptor(forwardTokenAndWrapFailures());
    }

    static JdkClientHttpRequestFactory requestFactory(Duration readTimeout) {
        HttpClient http = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(http);
        requests.setReadTimeout(readTimeout);
        return requests;
    }

    /**
     * A clone of the load-balanced builder with payment's longer read timeout. The
     * interceptors (token, load balancer) are kept; travel and user keep 2 s.
     */
    static RestClient.Builder paymentBuilder(RestClient.Builder loadBalanced) {
        return loadBalanced.clone().requestFactory(requestFactory(PAYMENT_READ_TIMEOUT));
    }

    /**
     * Runs before the load balancer's interceptor (registered first), so the URL
     * host is still the service name.
     * <ul>
     * <li>Sends the caller's token on: travel and user check it too (ADR-013).
     * Known limit (docs/auth.md): booking has no service identity of its own.</li>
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

    @Bean
    PaymentApi paymentApi(@LoadBalanced RestClient.Builder builder,
            @Value("${travelplan.clients.payment-url:http://payment}") String url) {
        return new PaymentApi(paymentBuilder(builder), url);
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
