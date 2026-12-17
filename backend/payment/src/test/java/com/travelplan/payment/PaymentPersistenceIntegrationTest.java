package com.travelplan.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.travelplan.payment.payment.PaymentMethod;
import com.travelplan.payment.payment.PaymentMethodDtos.CreatePaymentMethodRequest;
import com.travelplan.payment.payment.PaymentMethodDtos.PaymentMethodResponse;
import com.travelplan.payment.payment.PaymentMethodDtos.UpdatePaymentMethodRequest;
import com.travelplan.payment.payment.PaymentMethodRepository;
import com.travelplan.payment.payment.PaymentProvider;
import com.travelplan.payment.service.PaymentMethodConflictException;
import com.travelplan.payment.service.PaymentMethodService;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest(properties = {"spring.cloud.vault.enabled=false", "spring.config.on-not-found=ignore",
        "eureka.client.register-with-eureka=false", "eureka.client.fetch-registry=false",
        "spring.jpa.hibernate.ddl-auto=validate"})
@Testcontainers
class PaymentPersistenceIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7")
            .withDatabaseName("payment_test").withUsername("payment_test").withPassword("payment_test");

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PaymentMethodRepository repository;

    @Autowired
    private PaymentMethodService service;

    @BeforeEach
    void cleanPaymentData() {
        jdbc.update("DELETE FROM payment_method_references");
        jdbc.update("DELETE FROM payment_methods");
    }

    @Test
    void flywayCreatesPaymentSchemaAndHibernateValidatesIt() {
        assertThat(
                jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables " + "WHERE table_schema = 'public' "
                        + "AND table_name IN ('payment_methods', 'payment_method_references')", Integer.class))
                .isEqualTo(2);

        assertThat(
                jdbc.queryForObject("SELECT COUNT(*) FROM flyway_schema_history WHERE success = true", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void stripeRecordIsCreatedUnavailable() {
        PaymentMethodResponse response = service
                .create(new CreatePaymentMethodRequest(PaymentProvider.STRIPE, "Stripe", true));

        assertThat(response.provider()).isEqualTo(PaymentProvider.STRIPE);
        assertThat(response.available()).isFalse();
        assertThat(response.enabled()).isTrue();
    }

    @Test
    void duplicateProviderIsRejected() {
        service.create(new CreatePaymentMethodRequest(PaymentProvider.PAYPAL, "PayPal", true));
        CreatePaymentMethodRequest duplicate = new CreatePaymentMethodRequest(PaymentProvider.PAYPAL, "Another PayPal",
                false);

        assertThatThrownBy(() -> service.create(duplicate)).isInstanceOf(PaymentMethodConflictException.class);
    }

    @Test
    void updatePreservesProviderAndStripeAvailability() {
        PaymentMethodResponse created = service
                .create(new CreatePaymentMethodRequest(PaymentProvider.STRIPE, "Stripe", true));

        PaymentMethodResponse updated = service.update(created.id(),
                new UpdatePaymentMethodRequest("Stripe Checkout", false));

        assertThat(updated.provider()).isEqualTo(PaymentProvider.STRIPE);
        assertThat(updated.available()).isFalse();
        assertThat(updated.enabled()).isFalse();
    }

    @Test
    void databaseRejectsStripeAvailabilityTrue() {
        UUID id = UUID.randomUUID();

        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO payment_methods
                    (id, provider, display_name, available, enabled, created_at, updated_at)
                VALUES (?, 'STRIPE', 'Invalid Stripe', true, true, now(), now())
                """, id)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void referenceBlockPreventsDeleteAndUnusedMethodCanBeDeleted() {
        PaymentMethod referenced = repository
                .saveAndFlush(new PaymentMethod(PaymentProvider.PAYPAL, "Referenced PayPal", true));
        jdbc.update("""
                INSERT INTO payment_method_references (id, payment_method_id, created_at)
                VALUES (?, ?, now())
                """, UUID.randomUUID(), referenced.getId());
        UUID referencedId = referenced.getId();

        assertThatThrownBy(() -> service.delete(referencedId)).isInstanceOf(PaymentMethodConflictException.class);

        PaymentMethod unused = repository
                .saveAndFlush(new PaymentMethod(PaymentProvider.STRIPE, "Unused Stripe", false));
        service.delete(unused.getId());

        assertThat(repository.findById(unused.getId())).isEmpty();
    }
}
