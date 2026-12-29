package com.travelplan.catalog.web;

import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import com.travelplan.catalog.recommendation.RecommendationUnavailableException;

/**
 * One error format for the whole service: RFC 9457 ProblemDetail (ADR-020). The
 * base class already maps Spring MVC errors (bad parameter, wrong method, no
 * route...) to 4xx ProblemDetails. L6 and L9 add the 503 for Elasticsearch and
 * Neo4j here.
 */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    /**
     * A {@code @Validated} controller's parameter rules ({@code q} length,
     * {@code page}, {@code size}): 400, not the 500 of the catch-all below. Same
     * answer as travel's TravelApiExceptionHandler.
     */
    @ExceptionHandler(ConstraintViolationException.class)
    ProblemDetail invalidParameters(ConstraintViolationException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid request parameters.");
    }

    @ExceptionHandler(SearchUnavailableException.class)
    ProblemDetail unavailable(SearchUnavailableException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "Search is temporarily unavailable.");
    }

    @ExceptionHandler(RecommendationUnavailableException.class)
    ProblemDetail recommendationsUnavailable(RecommendationUnavailableException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "Recommendations are temporarily unavailable.");
    }

    /** A real bug: logged with its stack trace, answered without it. */
    @ExceptionHandler(Exception.class)
    ProblemDetail unexpected(Exception e) {
        log.error("Unexpected error", e);
        return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "Unexpected error.");
    }
}
