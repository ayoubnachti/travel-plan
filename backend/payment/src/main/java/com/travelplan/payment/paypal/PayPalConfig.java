package com.travelplan.payment.paypal;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * The PayPal client. Settings are enabled here, not on the application class,
 * so web slice tests need no PayPal keys.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PayPalProperties.class)
class PayPalConfig {

    /**
     * 2 s to connect to PayPal, for every call. Only PayPal: travel keeps 1 s
     * (client/RemoteClientsConfig).
     */
    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);

    /** 3 s to answer once connected: token, create order and read order. */
    static final Duration READ_TIMEOUT = Duration.ofSeconds(3);

    /**
     * 10 s to answer a capture or a refund. A real card capture took more than 3 s
     * at PayPal. booking stops waiting after 4 s and keeps the booking
     * {@code PENDING}, but payment must still get PayPal's answer and save it: then
     * the next identical request (same booking, same payment) is answered from the
     * row, without asking PayPal again. A 3 s limit would throw that answer away
     * while the money may already be taken.
     */
    static final Duration MONEY_READ_TIMEOUT = Duration.ofSeconds(10);

    @Bean
    PayPalClient payPalClient(PayPalProperties settings, Clock clock) {
        return new PayPalClient(payPalRestClientBuilder(), settings, clock);
    }

    /**
     * A fresh builder, never the load-balanced one from client/RemoteClientsConfig:
     * that one adds the caller's JWT to every request, and PayPal must never
     * receive it. One HTTP client (2 s to connect), and the read timeout chosen per
     * call by {@link #readTimeout(URI)}.
     */
    static RestClient.Builder payPalRestClientBuilder() {
        HttpClient http = payPalHttpClient();
        JdkClientHttpRequestFactory quick = requestFactory(http, READ_TIMEOUT);
        JdkClientHttpRequestFactory moneyMoves = requestFactory(http, MONEY_READ_TIMEOUT);
        ClientHttpRequestFactory requests = (uri, method) -> {
            JdkClientHttpRequestFactory chosen = MONEY_READ_TIMEOUT.equals(readTimeout(uri)) ? moneyMoves : quick;
            return chosen.createRequest(uri, method);
        };
        return RestClient.builder().requestFactory(requests);
    }

    /**
     * 10 s for {@code POST /v2/checkout/orders/{id}/capture} and
     * {@code POST /v2/payments/captures/{id}/refund}, 3 s for every other call.
     */
    static Duration readTimeout(URI uri) {
        String path = uri.getPath();
        return path.endsWith("/capture") || path.endsWith("/refund") ? MONEY_READ_TIMEOUT : READ_TIMEOUT;
    }

    static HttpClient payPalHttpClient() {
        return HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
    }

    private static JdkClientHttpRequestFactory requestFactory(HttpClient http, Duration readTimeout) {
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(http);
        requests.setReadTimeout(readTimeout);
        return requests;
    }
}
