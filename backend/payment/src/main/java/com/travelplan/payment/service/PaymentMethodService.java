package com.travelplan.payment.service;

import com.travelplan.payment.payment.PaymentMethod;
import com.travelplan.payment.payment.PaymentMethodDtos.CreatePaymentMethodRequest;
import com.travelplan.payment.payment.PaymentMethodDtos.PaymentMethodResponse;
import com.travelplan.payment.payment.PaymentMethodDtos.UpdatePaymentMethodRequest;
import com.travelplan.payment.payment.PaymentMethodRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class PaymentMethodService {

    private final PaymentMethodRepository methods;

    public PaymentMethodService(PaymentMethodRepository methods) {
        this.methods = methods;
    }

    public PaymentMethodResponse create(CreatePaymentMethodRequest request) {
        if (methods.findByProvider(request.provider()).isPresent()) {
            throw new PaymentMethodConflictException("A " + request.provider() + " payment method already exists.");
        }

        PaymentMethod method = new PaymentMethod(request.provider(), request.displayName().trim(), request.enabled());
        try {
            return PaymentMethodResponse.of(methods.saveAndFlush(method));
        } catch (DataIntegrityViolationException e) {
            throw new PaymentMethodConflictException("A " + request.provider() + " payment method already exists.");
        }
    }

    @Transactional(readOnly = true)
    public List<PaymentMethodResponse> list() {
        return methods.findAll().stream().map(PaymentMethodResponse::of).toList();
    }

    @Transactional(readOnly = true)
    public PaymentMethodResponse get(UUID id) {
        return PaymentMethodResponse.of(getMethod(id));
    }

    public PaymentMethodResponse update(UUID id, UpdatePaymentMethodRequest request) {
        PaymentMethod method = getMethod(id);
        method.update(request.displayName().trim(), request.enabled());
        return PaymentMethodResponse.of(methods.saveAndFlush(method));
    }

    public void delete(UUID id) {
        getMethod(id);

        try {
            methods.deleteById(id);
            methods.flush();
        } catch (DataIntegrityViolationException _) {
            throw new PaymentMethodConflictException(
                    "This payment method is in use and cannot be deleted. Disable it instead.");
        }
    }

    private PaymentMethod getMethod(UUID id) {
        return methods.findById(id).orElseThrow(() -> new PaymentMethodNotFoundException(id));
    }
}
