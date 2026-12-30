package com.travelplan.payment;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(properties = {"spring.cloud.vault.enabled=false", "spring.config.on-not-found=ignore",
        "eureka.client.register-with-eureka=false", "eureka.client.fetch-registry=false",
        "travelplan.paypal.client-id=test-client-id", "travelplan.paypal.client-secret=dev-only-paypal-secret"})
@Testcontainers
class PaymentApplicationTests {
    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7")
            .withDatabaseName("payment_test").withUsername("payment_test").withPassword("payment_test");

    @Test
    void contextLoads() {
    }

}
