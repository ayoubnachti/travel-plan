package com.travelplan.payment;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class PaymentApplication {

    public static void main(String[] args) {
        SpringApplication.run(PaymentApplication.class, args);
    }

    /**
     * Today's date for the 3-day rule (UTC) and the PayPal token's expiry. A bean
     * so tests can fix the time.
     */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

}
