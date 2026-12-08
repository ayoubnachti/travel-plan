package com.travelplan.booking;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {"eureka.client.register-with-eureka=false", "eureka.client.fetch-registry=false"})
class BookingApplicationTests {

    @Test
    void contextLoads() {
    }

}
