package com.travelplan.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.travelplan.payment.payment.PaymentMethod;
import com.travelplan.payment.payment.PaymentMethodDtos.CreatePaymentMethodRequest;
import com.travelplan.payment.payment.PaymentMethodDtos.PaymentMethodResponse;
import com.travelplan.payment.payment.PaymentMethodDtos.UpdatePaymentMethodRequest;
import com.travelplan.payment.payment.PaymentMethodRepository;
import com.travelplan.payment.payment.PaymentProvider;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * The rules behind the 404s and 409s of the payment methods API (ADR-014,
 * ADR-020).
 */
class PaymentMethodServiceTest {

    private final PaymentMethodRepository methods = mock(PaymentMethodRepository.class);
    private final PaymentMethodService service = new PaymentMethodService(methods);

    private final PaymentMethod paypal = new PaymentMethod(PaymentProvider.PAYPAL, "PayPal", true);
    private final UUID unknownId = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @BeforeEach
    void saveReturnsItsArgument() {
        given(methods.saveAndFlush(any())).willAnswer(call -> call.getArgument(0));
    }

    // --- create

    @Test
    void createStoresATrimmedName() {
        PaymentMethodResponse created = service
                .create(new CreatePaymentMethodRequest(PaymentProvider.PAYPAL, "  PayPal  ", true));

        ArgumentCaptor<PaymentMethod> saved = ArgumentCaptor.forClass(PaymentMethod.class);
        verify(methods).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getDisplayName()).isEqualTo("PayPal");
        assertThat(created.id()).isEqualTo(saved.getValue().getId());
        assertThat(created.provider()).isEqualTo(PaymentProvider.PAYPAL);
        assertThat(created.available()).isTrue();
        assertThat(created.enabled()).isTrue();
    }

    @Test
    void stripeIsAlwaysCreatedUnavailable() {
        PaymentMethodResponse created = service
                .create(new CreatePaymentMethodRequest(PaymentProvider.STRIPE, "Stripe", true));

        assertThat(created.available()).isFalse();
        assertThat(created.enabled()).isTrue();
    }

    @Test
    void duplicateProviderIs409WithoutSaving() {
        given(methods.findByProvider(PaymentProvider.PAYPAL)).willReturn(Optional.of(paypal));
        CreatePaymentMethodRequest request = new CreatePaymentMethodRequest(PaymentProvider.PAYPAL, "PayPal 2", true);

        assertThatThrownBy(() -> service.create(request)).isInstanceOf(PaymentMethodConflictException.class)
                .hasMessageContaining("PAYPAL");
        verify(methods, never()).saveAndFlush(any());
    }

    @Test
    void duplicateCreatedByTheOtherReplicaIs409() {
        // The pre-check passed, then the UNIQUE (provider) constraint fired on insert.
        given(methods.saveAndFlush(any()))
                .willThrow(new DataIntegrityViolationException("payment_methods_provider_key"));
        CreatePaymentMethodRequest request = new CreatePaymentMethodRequest(PaymentProvider.PAYPAL, "PayPal", true);

        assertThatThrownBy(() -> service.create(request)).isInstanceOf(PaymentMethodConflictException.class)
                .hasMessageContaining("PAYPAL");
    }

    // --- read

    @Test
    void listMapsEveryMethod() {
        PaymentMethod stripe = new PaymentMethod(PaymentProvider.STRIPE, "Stripe", false);
        given(methods.findAll()).willReturn(List.of(paypal, stripe));

        assertThat(service.list()).extracting(PaymentMethodResponse::provider).containsExactly(PaymentProvider.PAYPAL,
                PaymentProvider.STRIPE);
    }

    @Test
    void getReturnsTheMethod() {
        given(methods.findById(paypal.getId())).willReturn(Optional.of(paypal));

        PaymentMethodResponse found = service.get(paypal.getId());

        assertThat(found.id()).isEqualTo(paypal.getId());
        assertThat(found.displayName()).isEqualTo("PayPal");
    }

    @Test
    void getUnknownIs404() {
        given(methods.findById(unknownId)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(unknownId)).isInstanceOf(PaymentMethodNotFoundException.class)
                .hasMessageContaining(unknownId.toString());
    }

    // --- update

    @Test
    void updateChangesNameAndEnabledOnly() {
        given(methods.findById(paypal.getId())).willReturn(Optional.of(paypal));

        PaymentMethodResponse updated = service.update(paypal.getId(),
                new UpdatePaymentMethodRequest("  PayPal EU  ", false));

        assertThat(updated.displayName()).isEqualTo("PayPal EU");
        assertThat(updated.enabled()).isFalse();
        assertThat(updated.provider()).isEqualTo(PaymentProvider.PAYPAL);
        assertThat(updated.available()).isTrue();
        assertThat(updated.updatedAt()).isAfterOrEqualTo(updated.createdAt());
        verify(methods).saveAndFlush(paypal);
    }

    @Test
    void updateUnknownIs404WithoutSaving() {
        given(methods.findById(unknownId)).willReturn(Optional.empty());
        UpdatePaymentMethodRequest request = new UpdatePaymentMethodRequest("PayPal", true);

        assertThatThrownBy(() -> service.update(unknownId, request)).isInstanceOf(PaymentMethodNotFoundException.class);
        verify(methods, never()).saveAndFlush(any());
    }

    // --- delete

    @Test
    void deleteRemovesAndFlushes() {
        given(methods.findById(paypal.getId())).willReturn(Optional.of(paypal));

        service.delete(paypal.getId());

        verify(methods).deleteById(paypal.getId());
        verify(methods).flush();
    }

    @Test
    void deleteUnknownIs404WithoutDeleting() {
        given(methods.findById(unknownId)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.delete(unknownId)).isInstanceOf(PaymentMethodNotFoundException.class);
        verify(methods, never()).deleteById(any());
    }

    @Test
    void deleteOfAMethodInUseIs409() {
        // ON DELETE RESTRICT fires on flush (ADR-007, ADR-014).
        given(methods.findById(paypal.getId())).willReturn(Optional.of(paypal));
        willThrow(new DataIntegrityViolationException("payment_method_references_method_fk")).given(methods).flush();
        UUID id = paypal.getId();

        assertThatThrownBy(() -> service.delete(id)).isInstanceOf(PaymentMethodConflictException.class)
                .hasMessageContaining("Disable it instead");
    }
}
