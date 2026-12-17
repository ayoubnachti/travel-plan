package com.travelplan.payment.payment;

import com.travelplan.payment.payment.PaymentMethodDtos.CreatePaymentMethodRequest;
import com.travelplan.payment.payment.PaymentMethodDtos.PaymentMethodResponse;
import com.travelplan.payment.payment.PaymentMethodDtos.UpdatePaymentMethodRequest;
import com.travelplan.payment.service.PaymentMethodService;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.ResponseStatus;

@RestController
@RequestMapping("/api/payment-methods")
class PaymentMethodController {

    private final PaymentMethodService service;

    PaymentMethodController(PaymentMethodService service) {
        this.service = service;
    }

    @PostMapping
    ResponseEntity<PaymentMethodResponse> create(@Valid @RequestBody CreatePaymentMethodRequest request) {
        PaymentMethodResponse response = service.create(request);
        return ResponseEntity.created(URI.create("/api/payment-methods/" + response.id())).body(response);
    }

    @GetMapping
    List<PaymentMethodResponse> list() {
        return service.list();
    }

    @GetMapping("/{id}")
    PaymentMethodResponse get(@PathVariable UUID id) {
        return service.get(id);
    }

    @PutMapping("/{id}")
    PaymentMethodResponse update(@PathVariable UUID id, @Valid @RequestBody UpdatePaymentMethodRequest request) {
        return service.update(id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable UUID id) {
        service.delete(id);
    }
}
