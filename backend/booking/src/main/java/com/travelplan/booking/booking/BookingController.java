package com.travelplan.booking.booking;

import com.travelplan.booking.booking.BookingDtos.AddBookingRequest;
import com.travelplan.booking.booking.BookingDtos.BookingResponse;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Subscriptions (docs/booking-api.md, docs/contracts.md section 4). Minimum
 * role per route in SecurityConfig; ownership in BookingService. Errors:
 * ApiExceptionHandler.
 */
@RestController
@RequestMapping("/api/bookings")
class BookingController {

    private final BookingService service;

    BookingController(BookingService service) {
        this.service = service;
    }

    @PostMapping
    ResponseEntity<BookingResponse> add(@AuthenticationPrincipal Jwt token,
            @Valid @RequestBody AddBookingRequest request) {
        Booking booking = service.add(Caller.of(token), request.travelId(), request.userId());
        return ResponseEntity.created(URI.create("/api/bookings/" + booking.getId())).body(BookingResponse.of(booking));
    }

    @GetMapping("/{id}")
    BookingResponse get(@PathVariable UUID id) {
        return BookingResponse.of(service.get(id));
    }

    /** No paging: a travel never has more bookings than its capacity. */
    @GetMapping
    List<BookingResponse> listForTravel(@RequestParam UUID travelId) {
        return service.listForTravel(travelId).stream().map(BookingResponse::of).toList();
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void cancel(@AuthenticationPrincipal Jwt token, @PathVariable UUID id) {
        service.cancel(Caller.of(token), id);
    }
}
