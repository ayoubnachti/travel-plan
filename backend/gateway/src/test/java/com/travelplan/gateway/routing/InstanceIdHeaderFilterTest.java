package com.travelplan.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.CLIENT_RESPONSE_ATTR;
import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_LOADBALANCER_RESPONSE_ATTR;

import org.junit.jupiter.api.Test;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.loadbalancer.DefaultResponse;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;

class InstanceIdHeaderFilterTest {

    private final InstanceIdHeaderFilter filter = new InstanceIdHeaderFilter();

    @Test
    void namesTheReplicaThatAnswered() {
        MockServerWebExchange exchange = exchange();

        filter.filter(exchange, ex -> {
            ex.getAttributes().put(GATEWAY_LOADBALANCER_RESPONSE_ATTR, chosen("user:replica-2"));
            ex.getAttributes().put(CLIENT_RESPONSE_ATTR, new Object());
            return ex.getResponse().setComplete();
        }).block();

        assertThat(exchange.getResponse().getHeaders().getFirst(InstanceIdHeaderFilter.HEADER))
                .isEqualTo("user:replica-2");
    }

    @Test
    void noHeaderWhenNoReplicaAnswered() {
        MockServerWebExchange exchange = exchange();

        // The load balancer chose a replica, but the connection failed: the gateway
        // answers itself.
        filter.filter(exchange, ex -> {
            ex.getAttributes().put(GATEWAY_LOADBALANCER_RESPONSE_ATTR, chosen("user:dead"));
            return ex.getResponse().setComplete();
        }).block();

        assertThat(exchange.getResponse().getHeaders().containsHeader(InstanceIdHeaderFilter.HEADER)).isFalse();
    }

    private static MockServerWebExchange exchange() {
        return MockServerWebExchange.from(MockServerHttpRequest.get("/api/users"));
    }

    private static DefaultResponse chosen(String instanceId) {
        return new DefaultResponse(new DefaultServiceInstance(instanceId, "user", "10.250.25.7", 8080, false));
    }
}
