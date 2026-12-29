package com.travelplan.payment.web;

import com.travelplan.payment.client.DependencyUnavailableException;
import com.travelplan.payment.client.RemoteNotFoundException;
import com.travelplan.payment.paypal.PayPalUnavailableException;
import com.travelplan.payment.service.PaymentConflictException;
import com.travelplan.payment.service.PaymentMethodConflictException;
import com.travelplan.payment.service.PaymentMethodNotFoundException;
import com.travelplan.payment.service.PaymentNotFoundException;
import com.travelplan.payment.service.PaymentRefusedException;
import com.travelplan.payment.service.PaymentUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
class PaymentApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(PaymentApiExceptionHandler.class);

    @ExceptionHandler({PaymentMethodNotFoundException.class, RemoteNotFoundException.class,
            PaymentNotFoundException.class})
    ProblemDetail notFound(RuntimeException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, exception.getMessage());
    }

    /** 402 is used only for this (docs/contracts.md section 1). */
    @ExceptionHandler(PaymentRefusedException.class)
    ProblemDetail refused(PaymentRefusedException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.PAYMENT_REQUIRED, exception.getMessage());
    }

    /** Another request holds the payment, or PayPal is still processing it. */
    @ExceptionHandler(PaymentUnavailableException.class)
    ProblemDetail paymentUnavailable(PaymentUnavailableException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, exception.getMessage());
    }

    @ExceptionHandler({PaymentMethodConflictException.class, PaymentConflictException.class})
    ProblemDetail conflict(RuntimeException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, exception.getMessage());
    }

    @ExceptionHandler(DependencyUnavailableException.class)
    ProblemDetail unavailable(DependencyUnavailableException exception) {
        log.warn("{} service unavailable: {}", exception.getService(),
                exception.getCause() == null ? "error status" : exception.getCause());
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, exception.getMessage());
    }

    /** PayPalClient has already logged the status, debug_id and issues. */
    @ExceptionHandler(PayPalUnavailableException.class)
    ProblemDetail payPalUnavailable(PayPalUnavailableException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, PayPalUnavailableException.MESSAGE);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ProblemDetail dataConflict(DataIntegrityViolationException exception) {
        log.info("Payment constraint violation answered with 409: {}", exception.getMostSpecificCause().getMessage());
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "This payment method cannot be modified or deleted because of existing restrictions.");
    }

    @ExceptionHandler(Exception.class)
    ProblemDetail unexpected(Exception exception) {
        log.error("Unexpected payment API error", exception);
        return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "Unexpected error.");
    }
}
