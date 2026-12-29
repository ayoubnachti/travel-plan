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
 * {@code paid_with}) are filled by service/SettlementService (capture and
 * refund, TP-105 step 2).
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

    /** The booking this payment is for, saved before the capture call. */
    public void attachBooking(UUID bookingId, Instant now) {
        this.bookingId = bookingId;
        this.updatedAt = now;
    }

    /**
     * The order is not approved: booking removes its row, so the payment is free
     * for the next try with a new booking id.
     */
    public void detachBooking(Instant now) {
        this.bookingId = null;
        this.updatedAt = now;
    }

    /** PayPal took the money. */
    public void markCaptured(String captureId, PayMethod paidWith, Instant now) {
        this.status = PaymentStatus.CAPTURED;
        this.paypalCaptureId = captureId;
        this.paidWith = paidWith;
        this.updatedAt = now;
    }

    /** PayPal refused: this payment can't be used again. */
    public void markRefused(Instant now) {
        this.status = PaymentStatus.REFUSED;
        this.updatedAt = now;
    }

    /** The money went back. {@code captureId} null keeps the saved one. */
    public void markRefunded(String captureId, Instant now) {
        this.status = PaymentStatus.REFUNDED;
        if (captureId != null) {
            this.paypalCaptureId = captureId;
        }
        this.updatedAt = now;
    }

    /** Never captured, and now it never will be: the booking was cancelled. */
    public void markClosed(UUID bookingId, Instant now) {
        this.status = PaymentStatus.CLOSED;
        this.bookingId = bookingId;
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
