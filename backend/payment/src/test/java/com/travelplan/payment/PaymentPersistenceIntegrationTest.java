package com.travelplan.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.travelplan.payment.payment.PayMethod;
import com.travelplan.payment.payment.Payment;
import com.travelplan.payment.payment.PaymentMethod;
import com.travelplan.payment.payment.PaymentMethodDtos.CreatePaymentMethodRequest;
import com.travelplan.payment.payment.PaymentMethodDtos.PaymentMethodResponse;
import com.travelplan.payment.payment.PaymentMethodDtos.UpdatePaymentMethodRequest;
import com.travelplan.payment.payment.PaymentMethodRepository;
import com.travelplan.payment.payment.PaymentProvider;
import com.travelplan.payment.payment.PaymentRepository;
import com.travelplan.payment.payment.PaymentStatus;
import com.travelplan.payment.service.PaymentMethodConflictException;
import com.travelplan.payment.service.PaymentMethodService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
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
        "spring.jpa.hibernate.ddl-auto=validate", "travelplan.paypal.client-id=test-client-id",
        "travelplan.paypal.client-secret=dev-only-paypal-secret"})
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
    private PaymentRepository payments;

    @Autowired
    private PaymentMethodService service;

    /**
     * Also deletes the PAYPAL and CARD rows V2 inserts: the tests for those rows
     * migrate their own schema (see below), so they don't depend on test order.
     */
    @BeforeEach
    void cleanPaymentData() {
        jdbc.update("DELETE FROM payments");
        jdbc.update("DELETE FROM payment_methods");
    }

    @Test
    void flywayCreatesPaymentSchemaAndHibernateValidatesIt() {
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables "
                        + "WHERE table_schema = 'public' AND table_name IN ('payment_methods', 'payments')",
                Integer.class)).isEqualTo(2);
        assertThat(
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM information_schema.tables "
                                + "WHERE table_schema = 'public' AND table_name = 'payment_method_references'",
                        Integer.class))
                .isZero();

        assertThat(
                jdbc.queryForObject("SELECT COUNT(*) FROM flyway_schema_history WHERE success = true", Integer.class))
                .isEqualTo(2);
    }

    @Test
    void migrationAddsPayPalAndCardAvailableAndEnabled() {
        String schema = "fresh_v2";
        flyway(schema, null).migrate();

        assertThat(method(schema, "PAYPAL")).containsEntry("display_name", "PayPal").containsEntry("available", true)
                .containsEntry("enabled", true);
        assertThat(method(schema, "CARD")).containsEntry("display_name", "Card").containsEntry("available", true)
                .containsEntry("enabled", true);
    }

    @Test
    void payPalRowFromBeforeV2KeepsItsNameAndItsSwitch() {
        String schema = "before_v2";
        flyway(schema, "1").migrate();
        jdbc.update("INSERT INTO " + schema + ".payment_methods "
                + "(id, provider, display_name, available, enabled, created_at, updated_at) "
                + "VALUES (gen_random_uuid(), 'PAYPAL', 'PayPal EU', true, false, now(), now())");

        flyway(schema, null).migrate();

        assertThat(method(schema, "PAYPAL")).containsEntry("display_name", "PayPal EU").containsEntry("enabled", false);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + schema + ".payment_methods WHERE provider = 'PAYPAL'",
                Integer.class)).isEqualTo(1);
        assertThat(method(schema, "CARD")).containsEntry("display_name", "Card").containsEntry("enabled", true);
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
    void cardRecordIsCreatedAvailable() {
        PaymentMethodResponse response = service
                .create(new CreatePaymentMethodRequest(PaymentProvider.CARD, "Card", false));

        assertThat(response.available()).isTrue();
        assertThat(response.enabled()).isFalse();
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
    void paymentIsSavedAndReadBack() {
        PaymentMethod card = repository.saveAndFlush(new PaymentMethod(PaymentProvider.CARD, "Card", true));
        Payment payment = payment(card, new BigDecimal("499.00"), "5O190127TN364715T");

        payments.saveAndFlush(payment);

        Payment read = payments.findById(payment.getId()).orElseThrow();
        assertThat(read.getUserId()).isEqualTo(payment.getUserId());
        assertThat(read.getTravelId()).isEqualTo(payment.getTravelId());
        assertThat(read.getPaymentMethodId()).isEqualTo(card.getId());
        assertThat(read.getMethod()).isEqualTo(PayMethod.CARD);
        assertThat(read.getAmount()).isEqualByComparingTo("499.00");
        assertThat(read.getCurrency()).isEqualTo("EUR");
        assertThat(read.getStatus()).isEqualTo(PaymentStatus.CREATED);
        assertThat(read.getPaypalOrderId()).isEqualTo("5O190127TN364715T");
        assertThat(read.getBookingId()).isNull();
        assertThat(read.getPaypalCaptureId()).isNull();
        assertThat(read.getPaidWith()).isNull();
        assertThat(read.getCreatedAt()).isEqualTo(payment.getCreatedAt());
    }

    @Test
    void amountZeroIsRefused() {
        PaymentMethod paypal = repository.saveAndFlush(new PaymentMethod(PaymentProvider.PAYPAL, "PayPal", true));
        Payment free = payment(paypal, BigDecimal.ZERO, "ORDER-FREE");

        assertThatThrownBy(() -> payments.saveAndFlush(free)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void duplicatePayPalOrderIdIsRefused() {
        PaymentMethod paypal = repository.saveAndFlush(new PaymentMethod(PaymentProvider.PAYPAL, "PayPal", true));
        payments.saveAndFlush(payment(paypal, BigDecimal.TEN, "ORDER-1"));
        Payment again = payment(paypal, BigDecimal.TEN, "ORDER-1");

        assertThatThrownBy(() -> payments.saveAndFlush(again)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void methodWithAPaymentCannotBeDeletedAndUnusedMethodCan() {
        PaymentMethod used = repository.saveAndFlush(new PaymentMethod(PaymentProvider.PAYPAL, "PayPal", true));
        payments.saveAndFlush(payment(used, BigDecimal.TEN, "ORDER-USED"));
        UUID usedId = used.getId();

        assertThatThrownBy(() -> service.delete(usedId)).isInstanceOf(PaymentMethodConflictException.class);
        assertThat(repository.findById(usedId)).isPresent();

        PaymentMethod unused = repository
                .saveAndFlush(new PaymentMethod(PaymentProvider.STRIPE, "Unused Stripe", false));
        service.delete(unused.getId());

        assertThat(repository.findById(unused.getId())).isEmpty();
    }

    private static Payment payment(PaymentMethod method, BigDecimal amount, String orderId) {
        PayMethod payMethod = PayMethod.valueOf(method.getProvider().name());
        return new Payment(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), method.getId(), payMethod, amount,
                "EUR", orderId, Instant.now().truncatedTo(ChronoUnit.MICROS));
    }

    /**
     * Flyway on a schema of its own in the same container, so a test can stop at
     * V1, add rows, then run V2, whatever the shared schema holds.
     */
    private static Flyway flyway(String schema, String target) {
        var config = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()).schemas(schema)
                .locations("classpath:db/migration");
        if (target != null) {
            config.target(target);
        }
        return config.load();
    }

    private Map<String, Object> method(String schema, String provider) {
        return jdbc.queryForMap(
                "SELECT display_name, available, enabled FROM " + schema + ".payment_methods WHERE provider = ?",
                provider);
    }
}
