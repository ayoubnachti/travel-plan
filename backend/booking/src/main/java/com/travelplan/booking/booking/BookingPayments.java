package com.travelplan.booking.booking;

import com.travelplan.booking.client.PaymentApi;
import com.travelplan.booking.client.PaymentApi.Answer;
import com.travelplan.booking.client.PaymentApi.CaptureRequest;
import com.travelplan.booking.client.PaymentApi.Captured;
import com.travelplan.booking.client.PaymentApi.Done;
import com.travelplan.booking.client.PaymentApi.NoAnswer;
import com.travelplan.booking.client.PaymentApi.NotPossible;
import com.travelplan.booking.client.PaymentApi.Refunded;
import com.travelplan.booking.client.PaymentApi.Refused;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * The capture and refund rules of a booking (docs/contracts.md sections 4 and
 * 5). Each call to payment runs outside any transaction; its result is then
 * written in a new short transaction by {@link BookingWriter}, under the
 * travel's seats lock, and only on a row that is still {@code PENDING}.
 */
@Component
class BookingPayments {

    private static final Logger log = LoggerFactory.getLogger(BookingPayments.class);

    static final String CANCELLED_DURING_CAPTURE = "This booking was cancelled.";

    private final PaymentApi payments;
    private final BookingWriter writer;
    private final BookingRepository bookings;

    BookingPayments(PaymentApi payments, BookingWriter writer, BookingRepository bookings) {
        this.payments = payments;
        this.writer = writer;
        this.bookings = bookings;
    }

    /**
     * Captures the money of a {@code PENDING} booking, with its {@code amount_due}.
     * <ul>
     * <li>done: {@code CONFIRMED} with what was paid; 201 if this request made the
     * booking ({@code created}), 200 for a resend</li>
     * <li>refused: booking deleted, place freed, 402</li>
     * <li>not possible: booking deleted, place freed, 404 or 409 with payment's
     * {@code detail}</li>
     * <li>no answer: stays {@code PENDING}, place kept, 202</li>
     * </ul>
     */
    Subscription capture(Booking booking, boolean created) {
        CaptureRequest request = new CaptureRequest(booking.getId(), booking.getUserId(), booking.getTravelId(),
                booking.getAmountDue());
        Answer<Captured> answer = payments.capture(booking.getPaymentId(), request);
        return switch (answer) {
            case Done<Captured>(Captured captured) -> confirm(booking, captured, created);
            case Refused<Captured>(String detail) -> {
                writer.deletePending(booking.getId(), booking.getTravelId());
                throw new PaymentRefusedException(detail);
            }
            case NotPossible<Captured>(int status, String detail) -> {
                writer.deletePending(booking.getId(), booking.getTravelId());
                throw status == 404
                        ? PaymentNotFoundException.fromPayment(detail)
                        : new BookingConflictException(detail);
            }
            case NoAnswer<Captured> _ -> new Subscription(booking, Subscription.Result.PENDING);
        };
    }

    /**
     * The money is taken. If the row is no longer {@code PENDING}, read it again:
     * confirmed by another request is a normal answer; cancelled or gone means the
     * money must go back.
     */
    private Subscription confirm(Booking booking, Captured captured, boolean created) {
        Subscription.Result result = created ? Subscription.Result.CREATED : Subscription.Result.RESENT;
        boolean confirmed = writer.confirmPending(booking.getId(), booking.getTravelId(), captured.amount(),
                PaidWith.valueOf(captured.paidWith()));
        Optional<Booking> now = bookings.findById(booking.getId());
        if (confirmed || now.map(b -> b.getStatus() == BookingStatus.CONFIRMED).orElse(false)) {
            return new Subscription(now.orElseThrow(), result);
        }
        if (now.map(b -> b.getStatus() == BookingStatus.PENDING).orElse(false)) {
            // Can't happen: the update above changes every PENDING row.
            log.error("Booking {} still PENDING after a capture of payment {}", booking.getId(),
                    booking.getPaymentId());
            return new Subscription(now.get(), Subscription.Result.PENDING);
        }
        // Cancelled (travel.deleted, user.deleted, a cancel) or gone during the
        // capture.
        Answer<Refunded> refund = payments.refund(booking.getPaymentId(), booking.getId());
        if (!(refund instanceof Done<Refunded>)) {
            log.error("Booking {} was cancelled during the capture of payment {}, and the refund did not go through:"
                    + " {}. Refund it by hand.", booking.getId(), booking.getPaymentId(), refund);
        }
        throw new BookingConflictException(CANCELLED_DURING_CAPTURE);
    }

    /**
     * Before a cancel: refund a booking that has a payment. Returns when the
     * booking can be cancelled, throws {@link RefundFailedException} (503) when
     * nothing must change.
     * <ul>
     * <li>no payment: nothing to refund</li>
     * <li>done ({@code REFUNDED} or {@code CLOSED}): cancel</li>
     * <li>no answer, or refused: 503</li>
     * <li>404 or 409 on a {@code PENDING} booking: nothing was ever paid for it,
     * cancel</li>
     * <li>404 or 409 on a {@code CONFIRMED} booking: 503, and an error in the log
     * (it should never happen)</li>
     * </ul>
     */
    void refundBeforeCancel(Booking booking) {
        UUID paymentId = booking.getPaymentId();
        if (paymentId == null) {
            return;
        }
        Answer<Refunded> answer = payments.refund(paymentId, booking.getId());
        switch (answer) {
            case Done<Refunded> _ -> {
                // refunded or closed: cancel
            }
            case NotPossible<Refunded>(int status, String detail) when booking.getStatus() == BookingStatus.PENDING ->
                log.info("Booking {}: payment {} answered {} to the refund ({}): nothing was paid, cancelled",
                        booking.getId(), paymentId, status, detail);
            case NotPossible<Refunded>(int status, String detail) -> {
                log.error("Booking {} is {} but payment {} answered {} to the refund: {}. Nothing was cancelled.",
                        booking.getId(), booking.getStatus(), paymentId, status, detail);
                throw new RefundFailedException();
            }
            case Refused<Refunded> _,NoAnswer<Refunded> _ -> throw new RefundFailedException();
        }
    }
}
