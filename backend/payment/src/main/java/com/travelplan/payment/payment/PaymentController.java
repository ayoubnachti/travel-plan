package com.travelplan.payment.payment;

import com.travelplan.payment.payment.PaymentDtos.CreatePaymentRequest;
import com.travelplan.payment.payment.PaymentDtos.PaymentConfigResponse;
import com.travelplan.payment.payment.PaymentDtos.PaymentResponse;
import com.travelplan.payment.service.PaymentService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Paying for a travel (docs/contracts.md section 5). Any role
 * (security/SecurityConfig).
 */
@RestController
@RequestMapping("/api/payments")
class PaymentController {

    private final PaymentService service;

    PaymentController(PaymentService service) {
        this.service = service;
    }

    @GetMapping("/config")
    PaymentConfigResponse config() {
        return service.config();
    }

    /** 201 without a Location header: there is no route to read a payment. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    PaymentResponse create(@Valid @RequestBody CreatePaymentRequest request, @AuthenticationPrincipal Jwt token) {
        return service.create(UUID.fromString(token.getSubject()), request);
    }
}
