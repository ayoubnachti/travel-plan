package com.travelplan.booking.booking;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * One traveler on one travel (ADR-002, docs/contracts.md section 4). Table
 * {@code bookings}, Flyway V1, V2 and V4. {@code travelId} and {@code userId}
 * are ids owned by the travel and user services.
 * <p>
 * Since V2 a booking has a status and the payment's result, and it can change:
 * it can be cancelled, and {@code userId} becomes null when the user is
 * deleted. {@code travel.deleted} and {@code user.deleted} cancel it or remove
 * its user, they never delete it. The only delete (L7): a {@code PENDING}
 * booking whose payment was refused or is not possible, so its place is free
 * and no booking is left (docs/contracts.md section 4). A {@code CONFIRMED} or
 * {@code CANCELLED} booking is never deleted.
 */
@Entity
@Table(name = "bookings")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED) // for JPA
public class Booking {

    @Id
    private UUID id;

    @Column(name = "travel_id", nullable = false, updatable = false)
    private UUID travelId;

    /** Null once the user is deleted: the booking stays. */
    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private BookingStatus status;

    /**
     * 0 when free, added by an admin, or while {@code PENDING}. Kept after a
     * cancel.
     */
    @Column(name = "amount_paid", nullable = false, precision = 8, scale = 2)
    private BigDecimal amountPaid;

    /** Null when nothing was paid. */
    @Enumerated(EnumType.STRING)
    @Column(name = "paid_with", length = 16)
    private PaidWith paidWith;

    /** Null without a payment. Unique: one payment pays for one booking. */
    @Column(name = "payment_id")
    private UUID paymentId;

    /** Set exactly when {@code status} is {@code CANCELLED}. */
    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    /**
     * The travel's price when the place was taken (V4): the amount every capture of
     * this booking sends. Null without a payment. Internal only: never in an API
     * answer.
     */
    @Column(name = "amount_due", precision = 8, scale = 2, updatable = false)
    private BigDecimal amountDue;

    /** A confirmed booking with nothing paid, as in phase 1. */
    public Booking(UUID travelId, UUID userId) {
        this.id = UUID.randomUUID();
        this.travelId = travelId;
        this.userId = userId;
        this.createdAt = Instant.now();
        this.status = BookingStatus.CONFIRMED;
        this.amountPaid = BigDecimal.ZERO;
    }

    /**
     * A booking waiting for its payment: it takes a place, 0 paid until the capture
     * is done.
     */
    static Booking pending(UUID travelId, UUID userId, UUID paymentId, BigDecimal amountDue) {
        Booking booking = new Booking(travelId, userId);
        booking.status = BookingStatus.PENDING;
        booking.paymentId = paymentId;
        booking.amountDue = amountDue;
        return booking;
    }
}
