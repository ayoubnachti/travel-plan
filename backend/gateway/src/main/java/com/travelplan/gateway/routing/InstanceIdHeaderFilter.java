package com.travelplan.gateway.routing;

import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.CLIENT_RESPONSE_ATTR;
import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_LOADBALANCER_RESPONSE_ATTR;

import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.loadbalancer.Response;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Adds {@code X-Instance-Id} to every answer that came from a service: the
 * Eureka instance id of the replica that answered (for example
 * {@code user:26f40921-...}), never its address. The load test counts it to
 * show load balancing and failover (ADR-003). Read when the answer is sent, so
 * after a retry it names the replica that really answered. Not set on the
 * gateway's own errors (no replica answered).
 */
@Component
class InstanceIdHeaderFilter implements GlobalFilter, Ordered {

    static final String HEADER = "X-Instance-Id";

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        exchange.getResponse().beforeCommit(() -> {
            if (exchange.getAttribute(CLIENT_RESPONSE_ATTR) != null) {
                Response<ServiceInstance> chosen = exchange.getAttribute(GATEWAY_LOADBALANCER_RESPONSE_ATTR);
                if (chosen != null && chosen.hasServer() && chosen.getServer().getInstanceId() != null) {
                    exchange.getResponse().getHeaders().set(HEADER, chosen.getServer().getInstanceId());
                }
            }
            return Mono.empty();
        });
        return chain.filter(exchange);
    }

    /** Before the Retry filters, so it is registered once per request. */
    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
