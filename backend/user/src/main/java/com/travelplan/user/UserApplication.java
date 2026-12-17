package com.travelplan.user;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
public class UserApplication {

    public static void main(String[] args) {
        SpringApplication.run(UserApplication.class, args);
    }

    /**
     * Runs the outbox relay (TP-16). Tests turn it off with
     * {@code travelplan.outbox.relay.enabled=false}.
     */
    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ConditionalOnProperty(name = "travelplan.outbox.relay.enabled", havingValue = "true", matchIfMissing = true)
    static class SchedulingConfiguration {
    }
}
