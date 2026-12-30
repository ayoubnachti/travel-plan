package com.travelplan.booking.booking;

import com.travelplan.booking.booking.BookingDtos.AddBookingRequest;
import com.travelplan.booking.booking.BookingDtos.BookingResponse;
import com.travelplan.booking.booking.BookingDtos.MyTripResponse;
import com.travelplan.booking.messaging.outbox.BookingEventRepublisher;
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
    private final BookingEventRepublisher republisher;

    BookingController(BookingService service, BookingEventRepublisher republisher) {
        this.service = service;
        this.republisher = republisher;
    }

    record RepublishResponse(int published) {
    }

    @PostMapping("/republish")
    @ResponseStatus(HttpStatus.ACCEPTED)
    RepublishResponse republish() {
        return new RepublishResponse(republisher.republish());
    }

    /**
     * 201 with Location: this request made the booking. 200: the same
     * {@code paymentId} again, the booking is confirmed. 202: payment did not
     * answer, the booking is {@code PENDING}; the web app sends the same request
     * again.
     */
    @PostMapping
    ResponseEntity<BookingResponse> add(@AuthenticationPrincipal Jwt token,
            @Valid @RequestBody AddBookingRequest request) {
        Subscription subscription = service.add(Caller.of(token), request.travelId(), request.userId(),
                request.paymentId());
        Booking booking = subscription.booking();
        BookingResponse body = BookingResponse.of(booking);
        return switch (subscription.result()) {
            case CREATED -> ResponseEntity.created(URI.create("/api/bookings/" + booking.getId())).body(body);
            case RESENT -> ResponseEntity.ok(body);
            case PENDING -> ResponseEntity.accepted().body(body);
        };
    }

    /** My trips. Not paged: one person's bookings. */
    @GetMapping("/me")
    List<MyTripResponse> myTrips(@AuthenticationPrincipal Jwt token) {
        return service.myTrips(Caller.of(token)).stream().map(MyTripResponse::of).toList();
    }

    @GetMapping("/places")
    BookingService.Places places(@RequestParam UUID travelId) {
        return service.places(travelId);
    }

    @GetMapping("/{id}")
    BookingResponse get(@AuthenticationPrincipal Jwt token, @PathVariable UUID id) {
        return BookingResponse.of(service.get(Caller.of(token), id));
    }

    /** No paging: a travel never has more active bookings than its capacity. */
    @GetMapping
    List<BookingResponse> listForTravel(@AuthenticationPrincipal Jwt token, @RequestParam UUID travelId) {
        return service.listForTravel(Caller.of(token), travelId).stream().map(BookingResponse::of).toList();
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void cancel(@AuthenticationPrincipal Jwt token, @PathVariable UUID id) {
        service.cancel(Caller.of(token), id);
    }
}
