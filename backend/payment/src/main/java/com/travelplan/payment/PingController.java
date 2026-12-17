package com.travelplan.payment;

import java.util.Map;

import org.springframework.cloud.client.serviceregistry.Registration;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// Temporary skeleton endpoint: proves gateway -> Eureka -> payment routing and load balancing.
// ADMIN only, like every API (security/SecurityConfig, ADR-013).
@RestController
@RequestMapping("/api/payment-methods")
public class PingController {

    private final Registration registration;

    PingController(Registration registration) {
        this.registration = registration;
    }

    @GetMapping("/ping")
    Map<String, String> ping() {
        return Map.of("service", "payment", "instance", registration.getInstanceId());
    }
}