package com.travelplan.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;

import com.travelplan.gateway.security.TestSecurity;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.loadbalancer.core.HealthCheckServiceInstanceListSupplier;
import org.springframework.cloud.loadbalancer.core.ServiceInstanceListSupplier;
import org.springframework.cloud.loadbalancer.support.LoadBalancerClientFactory;
import org.springframework.context.annotation.Import;

/**
 * The failover settings (ADR-003) are really in use. Both can fail silently:
 * the health-check load balancer is skipped when no WebClient.Builder exists,
 * and a filter that doesn't bind would leave the routes without retry.
 */
@SpringBootTest(properties = "eureka.client.enabled=false")
@Import(TestSecurity.class)
class GatewayFailoverConfigTest {

    @Autowired
    private LoadBalancerClientFactory loadBalancers;

    @Autowired
    private RouteLocator routes;

    @Test
    void loadBalancerChecksReplicaHealth() {
        for (String service : new String[]{"user", "travel", "booking", "payment", "catalog"}) {
            assertThat(loadBalancers.getInstance(service, ServiceInstanceListSupplier.class)).as(service)
                    .isInstanceOf(HealthCheckServiceInstanceListSupplier.class);
        }
    }

    @Test
    void everyRouteRetriesReadsOnConnectionErrors() {
        List<Route> all = routes.getRoutes().collectList().block();
        assertThat(all).extracting(Route::getId).containsExactlyInAnyOrder("user", "travel", "booking", "payment",
                "catalog");
        for (Route route : all) {
            List<String> retries = route.getFilters().stream().map(Object::toString).filter(f -> f.contains("Retry"))
                    .toList();
            // Exactly one: two Retry filters share one attempt counter and halve each
            // other's retries.
            assertThat(retries).as(route.getId()).hasSize(1);
            assertThat(retries.get(0)).contains("GET", "IOException", "PT0.25S").doesNotContain("POST", "DELETE");
        }
    }
}
