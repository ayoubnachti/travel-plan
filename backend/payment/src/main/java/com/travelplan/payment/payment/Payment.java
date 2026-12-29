package com.travelplan.payment.payment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One PayPal order for one travel (V2__payments.sql). {@code user_id} and
 * {@code travel_id} live in other databases, so they have no foreign key. The
 * capture columns ({@code booking_id}, {@code paypal_capture_id},
 * {@code paid_with}) are filled by step 2 of TP-105.
 */
@Entity
@Table(name = "payments")
public class Payment {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "travel_id", nullable = false, updatable = false)
    private UUID travelId;

    @Column(name = "payment_method_id", nullable = false, updatable = false)
    private UUID paymentMethodId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16, updatable = false)
    private PayMethod method;

    @Column(nullable = false, precision = 8, scale = 2, updatable = false)
    private BigDecimal amount;

    @Column(nullable = false, length = 3, updatable = false)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private PaymentStatus status;

    @Column(name = "paypal_order_id", nullable = false, length = 64, updatable = false)
    private String paypalOrderId;

    @Column(name = "booking_id")
    private UUID bookingId;

    @Column(name = "paypal_capture_id", length = 64)
    private String paypalCaptureId;

    @Enumerated(EnumType.STRING)
    @Column(name = "paid_with", length = 16)
    private PayMethod paidWith;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Payment() {
    }

    /** A new payment: the PayPal order exists, no money has moved. */
    public Payment(UUID id, UUID userId, UUID travelId, UUID paymentMethodId, PayMethod method, BigDecimal amount,
            String currency, String paypalOrderId, Instant now) {
        this.id = id;
        this.userId = userId;
        this.travelId = travelId;
        this.paymentMethodId = paymentMethodId;
        this.method = method;
        this.amount = amount;
        this.currency = currency;
        this.status = PaymentStatus.CREATED;
        this.paypalOrderId = paypalOrderId;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public UUID getTravelId() {
        return travelId;
    }

    public UUID getPaymentMethodId() {
        return paymentMethodId;
    }

    public PayMethod getMethod() {
        return method;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getCurrency() {
        return currency;
    }

    public PaymentStatus getStatus() {
        return status;
    }

    public String getPaypalOrderId() {
        return paypalOrderId;
    }

    public UUID getBookingId() {
        return bookingId;
    }

    public String getPaypalCaptureId() {
        return paypalCaptureId;
    }

    public PayMethod getPaidWith() {
        return paidWith;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
