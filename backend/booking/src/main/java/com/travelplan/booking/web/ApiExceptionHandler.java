package com.travelplan.booking.web;

import com.travelplan.booking.booking.BookingConflictException;
import com.travelplan.booking.booking.BookingBadRequestException;
import com.travelplan.booking.booking.BookingForbiddenException;
import com.travelplan.booking.booking.BookingNotFoundException;
import com.travelplan.booking.client.DependencyUnavailableException;
import com.travelplan.booking.client.RemoteNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * One error format for the whole service: RFC 9457 ProblemDetail (ADR-020). The
 * base class already maps Spring MVC errors (bad JSON, validation, wrong
 * method...) to 4xx ProblemDetails.
 */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler({BookingNotFoundException.class, RemoteNotFoundException.class})
    ProblemDetail notFound(RuntimeException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler(BookingForbiddenException.class)
    ProblemDetail forbidden(BookingForbiddenException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, e.getMessage());
    }

    @ExceptionHandler(BookingConflictException.class)
    ProblemDetail conflict(BookingConflictException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
    }

    @ExceptionHandler(BookingBadRequestException.class)
    ProblemDetail badRequest(BookingBadRequestException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    /**
     * The unique index on active bookings (Flyway V2), if the check under the lock
     * is ever bypassed.
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    ProblemDetail dataConflict(DataIntegrityViolationException e) {
        log.info("Constraint violation answered with 409: {}", e.getMostSpecificCause().getMessage());
        String cause = e.getMostSpecificCause().getMessage();
        if (cause != null && cause.contains("feedback_user_travel_key")) {
            return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "You have already rated this trip.");
        }
        if (cause != null && cause.contains("reports_reporter_target_key")) {
            return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "You have already reported this target.");
        }
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "This traveler is already subscribed to this travel.");
    }

    /**
     * travel or user down, too slow or answering 5xx. Logged without stack trace,
     * like the gateway's 503.
     */
    @ExceptionHandler(DependencyUnavailableException.class)
    ProblemDetail unavailable(DependencyUnavailableException e) {
        log.warn("{} service unavailable: {}", e.getService(), e.getCause() == null ? "error status" : e.getCause());
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
    }

    /** A real bug: logged with its stack trace, answered without it. */
    @ExceptionHandler(Exception.class)
    ProblemDetail unexpected(Exception e) {
        log.error("Unexpected error", e);
        return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "Unexpected error.");
    }
}
