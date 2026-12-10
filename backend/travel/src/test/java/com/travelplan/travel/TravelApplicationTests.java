package com.travelplan.travel;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {"eureka.client.register-with-eureka=false", "eureka.client.fetch-registry=false",
        "spring.cloud.vault.enabled=false"})
class TravelApplicationTests {

    @Test
    void contextLoads() {
    }

}