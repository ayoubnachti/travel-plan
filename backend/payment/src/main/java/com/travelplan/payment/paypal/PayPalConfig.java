package com.travelplan.payment.paypal;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * The PayPal client. Settings are enabled here, not on the application class,
 * so web slice tests need no PayPal keys.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PayPalProperties.class)
class PayPalConfig {

    @Bean
    PayPalClient payPalClient(PayPalProperties settings, Clock clock) {
        return new PayPalClient(payPalRestClientBuilder(), settings, clock);
    }

    /**
     * A fresh builder, never the load-balanced one from client/RemoteClientsConfig:
     * that one adds the caller's JWT to every request, and PayPal must never
     * receive it. 1 s to connect, 3 s to answer: the gateway gives up after 5 s.
     */
    static RestClient.Builder payPalRestClientBuilder() {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(http);
        requests.setReadTimeout(Duration.ofSeconds(3));
        return RestClient.builder().requestFactory(requests);
    }
}
