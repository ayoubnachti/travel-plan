package com.travelplan.payment.service;

import com.travelplan.payment.client.TravelApi;
import com.travelplan.payment.client.TravelApi.TravelInfo;
import com.travelplan.payment.payment.PayMethod;
import com.travelplan.payment.payment.Payment;
import com.travelplan.payment.payment.PaymentDtos.CreatePaymentRequest;
import com.travelplan.payment.payment.PaymentDtos.PaymentConfigResponse;
import com.travelplan.payment.payment.PaymentDtos.PaymentResponse;
import com.travelplan.payment.payment.PaymentMethod;
import com.travelplan.payment.payment.PaymentMethodRepository;
import com.travelplan.payment.payment.PaymentRepository;
import com.travelplan.payment.paypal.PayPalClient;
import com.travelplan.payment.paypal.PayPalProperties;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Creating a payment (docs/contracts.md section 5). Not transactional: no
 * database transaction stays open during the calls to travel and PayPal. Each
 * repository call is its own short transaction.
 */
@Service
public class PaymentService {

    public static final String CURRENCY = "EUR";

    private final TravelApi travels;
    private final PayPalClient paypal;
    private final PaymentMethodRepository methods;
    private final PaymentRepository payments;
    private final PayPalProperties settings;
    private final Clock clock;

    public PaymentService(TravelApi travels, PayPalClient paypal, PaymentMethodRepository methods,
            PaymentRepository payments, PayPalProperties settings, Clock clock) {
        this.travels = travels;
        this.paypal = paypal;
        this.methods = methods;
        this.payments = payments;
        this.settings = settings;
        this.clock = clock;
    }

    /** {@code methods}: PAYPAL then CARD, only those switched on. */
    public PaymentConfigResponse config() {
        List<PayMethod> usable = Arrays.stream(PayMethod.values()).filter(method -> usable(method).isPresent())
                .toList();
        return new PaymentConfigResponse(settings.clientId(), CURRENCY, usable);
    }

    /**
     * Checks in the contract's order (404, then 409 free, method off, fewer than 3
     * days), then creates the PayPal order, then saves the payment. If the save
     * fails, the order is never approved and no money moves.
     */
    public PaymentResponse create(UUID userId, CreatePaymentRequest request) {
        TravelInfo travel = travels.get(request.travelId());

        BigDecimal price = travel.priceOrZero();
        if (price.signum() <= 0) {
            throw new PaymentConflictException("This travel is free: there is nothing to pay.");
        }

        PaymentMethod method = usable(request.method()).orElseThrow(
                () -> new PaymentConflictException("Paying with " + request.method() + " is switched off."));

        if (!ThreeDayRule.allows(travel.startDate(), LocalDate.now(clock))) {
            throw new PaymentConflictException(
                    "Paying closes " + ThreeDayRule.DAYS + " days before the travel starts.");
        }

        UUID id = UUID.randomUUID();
        BigDecimal amount = price.setScale(2);
        String orderId = paypal.createOrder(id, request.method(), amount, CURRENCY);

        Payment payment = payments.save(new Payment(id, userId, request.travelId(), method.getId(), request.method(),
                amount, CURRENCY, orderId, clock.instant()));
        return PaymentResponse.of(payment);
    }

    private Optional<PaymentMethod> usable(PayMethod method) {
        return methods.findByProvider(method.provider()).filter(m -> m.isAvailable() && m.isEnabled());
    }
}
