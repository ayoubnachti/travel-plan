package com.travelplan.booking;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class BookingApplication {

    public static void main(String[] args) {
        SpringApplication.run(BookingApplication.class, args);
    }

    /**
     * Today's date for "travel already started" (UTC). A bean so tests can fix the
     * date.
     */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

}
