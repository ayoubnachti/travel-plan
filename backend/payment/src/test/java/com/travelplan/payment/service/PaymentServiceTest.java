package com.travelplan.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.travelplan.payment.client.DependencyUnavailableException;
import com.travelplan.payment.client.RemoteNotFoundException;
import com.travelplan.payment.client.TravelApi;
import com.travelplan.payment.client.TravelApi.TravelInfo;
import com.travelplan.payment.payment.PayMethod;
import com.travelplan.payment.payment.Payment;
import com.travelplan.payment.payment.PaymentDtos.CreatePaymentRequest;
import com.travelplan.payment.payment.PaymentDtos.PaymentConfigResponse;
import com.travelplan.payment.payment.PaymentDtos.PaymentResponse;
import com.travelplan.payment.payment.PaymentMethod;
import com.travelplan.payment.payment.PaymentMethodRepository;
import com.travelplan.payment.payment.PaymentProvider;
import com.travelplan.payment.payment.PaymentRepository;
import com.travelplan.payment.payment.PaymentStatus;
import com.travelplan.payment.paypal.PayPalClient;
import com.travelplan.payment.paypal.PayPalProperties;
import com.travelplan.payment.paypal.PayPalUnavailableException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

    private static final Instant NOW = Instant.parse("2027-01-01T23:30:00Z");
    private static final LocalDate TODAY = LocalDate.of(2027, 1, 1);
    private static final UUID USER = UUID.fromString("8b0d3f2e-5d55-4c39-9f5c-0d6f3c1f1a11");
    private static final UUID TRAVEL = UUID.fromString("3f0d1c7e-1a52-4f7b-8a0e-5d2c9b7e6f10");

    @Mock
    private TravelApi travels;
    @Mock
    private PayPalClient paypal;
    @Mock
    private PaymentMethodRepository methods;
    @Mock
    private PaymentRepository payments;

    private PaymentService service;

    @BeforeEach
    void setUp() {
        service = new PaymentService(travels, paypal, methods, payments, new PayPalProperties("test-client-id",
                "dev-only-paypal-secret", "https://paypal.test", "https://travel.test/my-trips"),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void createsTheOrderThenSavesTheTravelsPriceAsCreated() {
        PaymentMethod card = method(PaymentProvider.CARD, true);
        travel(TODAY.plusDays(3), new BigDecimal("499"));
        given(methods.findByProvider(PaymentProvider.CARD)).willReturn(Optional.of(card));
        given(paypal.createOrder(any(), any(), any(), any())).willReturn("5O190127TN364715T");
        given(payments.save(any())).willAnswer(invocation -> invocation.getArgument(0));

        PaymentResponse response = service.create(USER, new CreatePaymentRequest(TRAVEL, PayMethod.CARD));

        ArgumentCaptor<Payment> saved = ArgumentCaptor.forClass(Payment.class);
        verify(payments).save(saved.capture());
        Payment payment = saved.getValue();
        assertThat(payment.getUserId()).isEqualTo(USER);
        assertThat(payment.getTravelId()).isEqualTo(TRAVEL);
        assertThat(payment.getPaymentMethodId()).isEqualTo(card.getId());
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.CREATED);
        assertThat(payment.getCreatedAt()).isEqualTo(NOW);
        verify(paypal).createOrder(payment.getId(), PayMethod.CARD, new BigDecimal("499.00"), "EUR");

        assertThat(response).isEqualTo(new PaymentResponse(payment.getId(), TRAVEL, PayMethod.CARD,
                new BigDecimal("499.00"), "EUR", "5O190127TN364715T"));
    }

    @Test
    void unknownTravelIsNotFoundBeforeAnyOtherCheck() {
        given(travels.get(TRAVEL)).willThrow(new RemoteNotFoundException("travel", TRAVEL.toString()));

        assertThatThrownBy(() -> create(PayMethod.PAYPAL)).isInstanceOf(RemoteNotFoundException.class);
        verifyNoInteractions(methods, paypal, payments);
    }

    @Test
    void travelNotAnsweringIsUnavailable() {
        given(travels.get(TRAVEL)).willThrow(new DependencyUnavailableException("travel", null));

        assertThatThrownBy(() -> create(PayMethod.PAYPAL)).isInstanceOf(DependencyUnavailableException.class);
        verifyNoInteractions(paypal, payments);
    }

    /** Free comes before the method and the 3-day checks. */
    @Test
    void freeTravelIsAConflictBeforeTheMethodAndTheDateAreChecked() {
        travel(TODAY, BigDecimal.ZERO);

        assertConflict(PayMethod.PAYPAL, "This travel is free: there is nothing to pay.");
        verifyNoInteractions(methods);
    }

    @Test
    void travelWithoutAPriceIsFree() {
        travel(TODAY.plusDays(10), null);

        assertConflict(PayMethod.PAYPAL, "This travel is free: there is nothing to pay.");
    }

    @Test
    void missingMethodIsAConflict() {
        travel(TODAY.plusDays(10), BigDecimal.TEN);
        given(methods.findByProvider(PaymentProvider.CARD)).willReturn(Optional.empty());

        assertConflict(PayMethod.CARD, "Paying with CARD is switched off.");
    }

    /** The method comes before the 3-day check. */
    @Test
    void switchedOffMethodIsAConflictBeforeTheDateIsChecked() {
        travel(TODAY.plusDays(1), BigDecimal.TEN);
        given(methods.findByProvider(PaymentProvider.PAYPAL))
                .willReturn(Optional.of(method(PaymentProvider.PAYPAL, false)));

        assertConflict(PayMethod.PAYPAL, "Paying with PAYPAL is switched off.");
    }

    @Test
    void unavailableMethodIsAConflict() {
        travel(TODAY.plusDays(10), BigDecimal.TEN);
        // Only Stripe is ever unavailable: an enabled Stripe row stands in for
        // "available = false".
        given(methods.findByProvider(PaymentProvider.CARD))
                .willReturn(Optional.of(method(PaymentProvider.STRIPE, true)));

        assertConflict(PayMethod.CARD, "Paying with CARD is switched off.");
    }

    @Test
    void twoDaysLeftIsAConflict() {
        travel(TODAY.plusDays(2), BigDecimal.TEN);
        given(methods.findByProvider(PaymentProvider.PAYPAL))
                .willReturn(Optional.of(method(PaymentProvider.PAYPAL, true)));

        assertConflict(PayMethod.PAYPAL, "Paying closes 3 days before the travel starts.");
    }

    @Test
    void threeDaysLeftPasses() {
        travel(TODAY.plusDays(3), BigDecimal.TEN);
        given(methods.findByProvider(PaymentProvider.PAYPAL))
                .willReturn(Optional.of(method(PaymentProvider.PAYPAL, true)));
        given(paypal.createOrder(any(), any(), any(), any())).willReturn("ORDER");
        given(payments.save(any())).willAnswer(invocation -> invocation.getArgument(0));

        assertThat(create(PayMethod.PAYPAL).paypalOrderId()).isEqualTo("ORDER");
    }

    @Test
    void nothingIsSavedWhenPayPalFails() {
        travel(TODAY.plusDays(10), BigDecimal.TEN);
        given(methods.findByProvider(PaymentProvider.PAYPAL))
                .willReturn(Optional.of(method(PaymentProvider.PAYPAL, true)));
        given(paypal.createOrder(any(), any(), any(), any())).willThrow(new PayPalUnavailableException(null));

        assertThatThrownBy(() -> create(PayMethod.PAYPAL)).isInstanceOf(PayPalUnavailableException.class);
        verify(payments, never()).save(any());
    }

    @Test
    void configListsPayPalThenCardWhenBothAreOn() {
        given(methods.findByProvider(PaymentProvider.PAYPAL))
                .willReturn(Optional.of(method(PaymentProvider.PAYPAL, true)));
        given(methods.findByProvider(PaymentProvider.CARD)).willReturn(Optional.of(method(PaymentProvider.CARD, true)));

        assertThat(service.config()).isEqualTo(new PaymentConfigResponse("test-client-id", "EUR",
                java.util.List.of(PayMethod.PAYPAL, PayMethod.CARD)));
    }

    @Test
    void configLeavesOutSwitchedOffAndMissingMethods() {
        given(methods.findByProvider(PaymentProvider.PAYPAL))
                .willReturn(Optional.of(method(PaymentProvider.PAYPAL, true)));
        given(methods.findByProvider(PaymentProvider.CARD))
                .willReturn(Optional.of(method(PaymentProvider.CARD, false)));
        assertThat(service.config().methods()).containsExactly(PayMethod.PAYPAL);

        given(methods.findByProvider(PaymentProvider.PAYPAL)).willReturn(Optional.empty());
        assertThat(service.config().methods()).isEmpty();
    }

    private PaymentResponse create(PayMethod method) {
        return service.create(USER, new CreatePaymentRequest(TRAVEL, method));
    }

    private void assertConflict(PayMethod method, String message) {
        assertThatThrownBy(() -> create(method)).isInstanceOf(PaymentConflictException.class).hasMessage(message);
        verifyNoInteractions(paypal, payments);
    }

    private void travel(LocalDate startDate, BigDecimal price) {
        given(travels.get(TRAVEL)).willReturn(new TravelInfo(TRAVEL, startDate, price));
    }

    private static PaymentMethod method(PaymentProvider provider, boolean enabled) {
        return new PaymentMethod(provider, provider.name(), enabled);
    }
}
