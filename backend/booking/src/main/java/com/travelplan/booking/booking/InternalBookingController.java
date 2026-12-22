package com.travelplan.booking.booking;

import com.travelplan.booking.booking.BookingDtos.ActiveCountResponse;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Routes for other services (docs/contracts.md section 1, "Internal routes"):
 * the gateway never routes {@code /internal/**}, and the caller forwards the
 * user's token, which SecurityConfig still checks.
 */
@RestController
class InternalBookingController {

    private final BookingService service;

    InternalBookingController(BookingService service) {
        this.service = service;
    }

    /** {@code travel} asks this before it deletes a travel: 409 if active > 0. */
    @GetMapping("/internal/bookings/active")
    ActiveCountResponse active(@RequestParam UUID travelId) {
        return new ActiveCountResponse(service.activeCount(travelId));
    }
}
