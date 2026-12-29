package com.travelplan.payment.payment;

import com.travelplan.payment.payment.InternalPaymentDtos.CaptureRequest;
import com.travelplan.payment.payment.InternalPaymentDtos.CaptureResponse;
import com.travelplan.payment.payment.InternalPaymentDtos.RefundRequest;
import com.travelplan.payment.payment.InternalPaymentDtos.RefundResponse;
import com.travelplan.payment.service.SettlementService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Capture and refund, called by {@code booking} (docs/contracts.md section 5).
 * Internal routes (section 1): the gateway never routes {@code /internal/**},
 * and the caller forwards the user's token, which SecurityConfig still checks.
 * The rules are in service/SettlementService.
 */
@RestController
@RequestMapping("/internal/payments/{id}")
class InternalPaymentController {

    private final SettlementService service;

    InternalPaymentController(SettlementService service) {
        this.service = service;
    }

    @PostMapping("/capture")
    CaptureResponse capture(@PathVariable UUID id, @Valid @RequestBody CaptureRequest request) {
        return service.capture(id, request);
    }

    @PostMapping("/refund")
    RefundResponse refund(@PathVariable UUID id, @Valid @RequestBody RefundRequest request) {
        return service.refund(id, request);
    }
}
