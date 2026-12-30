package com.travelplan.payment.service;

import com.travelplan.payment.payment.InternalPaymentDtos.CaptureRequest;
import com.travelplan.payment.payment.InternalPaymentDtos.CaptureResponse;
import com.travelplan.payment.payment.InternalPaymentDtos.RefundRequest;
import com.travelplan.payment.payment.InternalPaymentDtos.RefundResponse;
import com.travelplan.payment.payment.PayMethod;
import com.travelplan.payment.payment.Payment;
import com.travelplan.payment.payment.PaymentRepository;
import com.travelplan.payment.payment.PaymentStatus;
import com.travelplan.payment.paypal.PayPalAnswer;
import com.travelplan.payment.paypal.PayPalAnswer.HttpError;
import com.travelplan.payment.paypal.PayPalAnswer.Ok;
import com.travelplan.payment.paypal.PayPalClient;
import com.travelplan.payment.paypal.PayPalOrder;
import com.travelplan.payment.paypal.PayPalRefund;
import com.travelplan.payment.paypal.PayPalUnavailableException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Capture and refund (docs/contracts.md section 5, the two
 * {@code /internal/payments/{id}/...} routes). Both can be sent again: the
 * money is taken once and given back once.
 * <p>
 * <b>One request at a time per payment.</b> Each request works in one
 * transaction that starts by locking the payment's row
 * ({@code FOR UPDATE NOWAIT}); a row another request holds is 503 at once. The
 * transaction <b>stays open during the PayPal call</b>, on purpose and unlike
 * {@code POST /api/payments}: a refund must not pass a capture that is still
 * running on another replica. PayPal's timeouts (paypal/PayPalConfig) limit how
 * long the row and its database connection are held: 2 s to connect, and 10 s
 * to read for the capture and the refund (3 s for reading the order first).
 * That is longer than booking waits (4 s): booking may answer {@code PENDING}
 * while this transaction still waits for PayPal, then saves PayPal's answer, so
 * the next identical request is answered from the row. A request that arrives
 * meanwhile gets 503 at once (NOWAIT), and booking keeps the booking
 * {@code PENDING}.
 * <p>
 * <b>Nothing is thrown after the row changed.</b> An exception inside the
 * transaction would roll the change back (a {@code REFUSED} would be lost). So
 * the rules return an {@link Outcome}, the transaction commits, and only then
 * is the outcome turned into the HTTP answer. The 404 and 409 checks that run
 * before any change may throw: there is nothing to roll back.
 */
@Service
public class SettlementService {

    private static final Logger log = LoggerFactory.getLogger(SettlementService.class);

    static final String OTHER_TRAVEL_OR_AMOUNT = "This payment is for another travel or another amount.";
    static final String OTHER_BOOKING = "This payment is already used by another booking.";
    static final String NOT_APPROVED = "This payment is not approved yet. Approve it in PayPal, then try again.";
    static final String FINISHED = "This payment is refunded or closed. Start again with a new payment.";

    private final PaymentRepository payments;
    private final PayPalClient paypal;
    private final TransactionOperations transactions;
    private final Clock clock;

    @Autowired
    public SettlementService(PaymentRepository payments, PayPalClient paypal,
            PlatformTransactionManager transactionManager, Clock clock) {
        this(payments, paypal, new TransactionTemplate(transactionManager), clock);
    }

    SettlementService(PaymentRepository payments, PayPalClient paypal, TransactionOperations transactions,
            Clock clock) {
        this.payments = payments;
        this.paypal = paypal;
        this.transactions = transactions;
        this.clock = clock;
    }

    /** What a request ended with, decided inside the transaction. */
    sealed interface Outcome {
    }

    record Captured(BigDecimal amount, String currency, PayMethod paidWith) implements Outcome {
    }

    record Refunded(BigDecimal amount, String currency) implements Outcome {
    }

    record Closed(String currency) implements Outcome {
    }

    record Refused() implements Outcome {
    }

    record Conflict(String detail) implements Outcome {
    }

    /** 503. {@code detail} null: PayPal did not answer. */
    record Unavailable(String detail) implements Outcome {
    }

    public CaptureResponse capture(UUID paymentId, CaptureRequest request) {
        Outcome outcome = inTransaction(() -> captureLocked(paymentId, request));
        if (outcome instanceof Captured(BigDecimal amount, String currency, PayMethod paidWith)) {
            return new CaptureResponse(PaymentStatus.CAPTURED, amount, currency, paidWith);
        }
        throw failure(outcome);
    }

    public RefundResponse refund(UUID paymentId, RefundRequest request) {
        Outcome outcome = inTransaction(() -> refundLocked(paymentId, request));
        return switch (outcome) {
            case Refunded(BigDecimal amount, String currency) ->
                new RefundResponse(PaymentStatus.REFUNDED, amount, currency);
            case Closed(String currency) ->
                new RefundResponse(PaymentStatus.CLOSED, BigDecimal.ZERO, currency);
            default -> throw failure(outcome);
        };
    }

    /**
     * Runs the rules in one transaction. Both catches are outside it: after a
     * failed lock or flush, PostgreSQL refuses everything else in that transaction,
     * and the template has already rolled it back.
     */
    private Outcome inTransaction(Supplier<Outcome> rules) {
        try {
            return transactions.execute(status -> rules.get());
        } catch (PessimisticLockingFailureException e) {
            throw new PaymentUnavailableException(PaymentUnavailableException.BUSY);
        } catch (DataIntegrityViolationException e) {
            // UNIQUE (booking_id): this booking id is already on another payment.
            log.info("Payment constraint violation answered with 409: {}", e.getMostSpecificCause().getMessage());
            throw new PaymentConflictException(OTHER_BOOKING);
        }
    }

    private static RuntimeException failure(Outcome outcome) {
        return switch (outcome) {
            case Refused() -> new PaymentRefusedException();
            case Conflict(String detail) -> new PaymentConflictException(detail);
            case Unavailable(String detail) when detail == null -> new PayPalUnavailableException(null);
            case Unavailable(String detail) -> new PaymentUnavailableException(detail);
            default -> new IllegalStateException("Unexpected outcome " + outcome);
        };
    }

    // ---------------------------------------------------------------- capture

    private Outcome captureLocked(UUID paymentId, CaptureRequest request) {
        Payment payment = payments.findForUpdate(paymentId).filter(found -> found.getUserId().equals(request.userId()))
                .orElseThrow(() -> new PaymentNotFoundException(paymentId));
        if (!payment.getTravelId().equals(request.travelId()) || payment.getAmount().compareTo(request.amount()) != 0) {
            throw new PaymentConflictException(OTHER_TRAVEL_OR_AMOUNT);
        }
        if (payment.getBookingId() != null && !payment.getBookingId().equals(request.bookingId())) {
            throw new PaymentConflictException(OTHER_BOOKING);
        }
        switch (payment.getStatus()) {
            case CAPTURED -> {
                return captured(payment);
            }
            case REFUSED -> {
                return new Refused();
            }
            case REFUNDED, CLOSED -> {
                return new Conflict(FINISHED);
            }
            case CREATED -> {
                // go on below
            }
        }

        if (payment.getBookingId() == null) {
            // First try. Flushed now, so a booking id already on another payment fails
            // here (409), before PayPal is called.
            payment.attachBooking(request.bookingId(), now());
            payments.saveAndFlush(payment);
        } else {
            // A retry: the first try may have taken the money without us getting the
            // answer, and PayPal forgets a request id after 6 hours. Read the order first.
            PayPalAnswer<PayPalOrder> read = paypal.getOrder(payment.getPaypalOrderId());
            if (read instanceof Ok<PayPalOrder>(PayPalOrder order)) {
                if (order.capture() != null) {
                    return applyCapture(payment, order);
                }
                if ("VOIDED".equals(order.status())) {
                    payment.markRefused(now());
                    return new Refused();
                }
                // Any other state: try the capture and let PayPal decide.
            } else {
                return readFailed(payment, read);
            }
        }

        String requestId = payment.getId() + "-" + payment.getBookingId();
        return applyCaptureAnswer(payment, paypal.captureOrder(payment.getPaypalOrderId(), requestId));
    }

    /** The error table of the capture call. */
    private Outcome applyCaptureAnswer(Payment payment, PayPalAnswer<PayPalOrder> answer) {
        return switch (answer) {
            case Ok<PayPalOrder>(PayPalOrder order) -> applyCapture(payment, order);
            case HttpError<PayPalOrder>(int status, String issue, String debugId) when status == 422 ->
                switch (issue == null ? "" : issue) {
                    case "ORDER_ALREADY_CAPTURED" -> {
                        PayPalAnswer<PayPalOrder> read = paypal.getOrder(payment.getPaypalOrderId());
                        yield read instanceof Ok<PayPalOrder>(PayPalOrder order)
                                ? applyCapture(payment, order)
                                : readFailed(payment, read);
                    }
                    case "ORDER_NOT_APPROVED", "PAYER_ACTION_REQUIRED" -> {
                        // booking removes its row on a 409: free the payment for the next try.
                        payment.detachBooking(now());
                        yield new Conflict(NOT_APPROVED);
                    }
                    case "ORDER_COMPLETION_IN_PROGRESS" ->
                        new Unavailable(PaymentUnavailableException.PAYPAL_PROCESSING);
                    default -> {
                        log.warn("Payment {} refused by PayPal: {}, debug_id {}", payment.getId(), issue, debugId);
                        payment.markRefused(now());
                        yield new Refused();
                    }
                };
            case HttpError<PayPalOrder>(int status, _, _) when status == 404 -> {
                // The order expired.
                payment.markRefused(now());
                yield new Refused();
            }
            default -> new Unavailable(null); // 400, 401, 403, 429, 5xx, timeout: booking_id kept
        };
    }

    /**
     * Reading the order failed: 404 means the order expired (refused), anything
     * else is 503 with the row unchanged.
     */
    private Outcome readFailed(Payment payment, PayPalAnswer<PayPalOrder> read) {
        if (read instanceof HttpError<PayPalOrder>(int status, _, _) && status == 404) {
            payment.markRefused(now());
            return new Refused();
        }
        return new Unavailable(null);
    }

    /**
     * The capture table. Reads the capture's status, never the order's: an order
     * can be {@code COMPLETED} while its capture is {@code DECLINED}.
     */
    private Outcome applyCapture(Payment payment, PayPalOrder order) {
        PayPalOrder.Capture capture = order.capture();
        if (capture == null) {
            log.warn("Payment {}: PayPal answered without a capture, order status {}", payment.getId(), order.status());
            return new Unavailable(PaymentUnavailableException.PAYPAL_PROCESSING);
        }
        String status = capture.status() == null ? "" : capture.status();
        switch (status) {
            case "COMPLETED" -> {
                if (capture.id() == null) {
                    break; // unknown, below
                }
                payment.markCaptured(capture.id(), paidWith(payment, order), now());
                return captured(payment);
            }
            case "DECLINED", "FAILED" -> {
                payment.markRefused(now());
                return new Refused();
            }
            case "PENDING" -> {
                return new Unavailable(PaymentUnavailableException.PAYPAL_PROCESSING);
            }
            case "REFUNDED", "PARTIALLY_REFUNDED" -> {
                payment.markRefunded(capture.id(), now());
                return new Conflict(FINISHED);
            }
            default -> {
                // unknown, below
            }
        }
        log.warn("Payment {}: unknown PayPal capture status {}", payment.getId(), capture.status());
        return new Unavailable(PaymentUnavailableException.PAYPAL_PROCESSING);
    }

    private static Captured captured(Payment payment) {
        return new Captured(payment.getAmount(), payment.getCurrency(), payment.getPaidWith());
    }

    /** {@code payment_source} from PayPal, or the payment's method. */
    private static PayMethod paidWith(Payment payment, PayPalOrder order) {
        return order.paidWith() != null ? order.paidWith() : payment.getMethod();
    }

    // ----------------------------------------------------------------- refund

    private Outcome refundLocked(UUID paymentId, RefundRequest request) {
        Payment payment = payments.findForUpdate(paymentId).orElseThrow(() -> new PaymentNotFoundException(paymentId));
        if (payment.getBookingId() != null && !payment.getBookingId().equals(request.bookingId())) {
            throw new PaymentConflictException(OTHER_BOOKING);
        }
        return switch (payment.getStatus()) {
            case REFUNDED -> new Refunded(payment.getAmount(), payment.getCurrency());
            case CLOSED, REFUSED -> new Closed(payment.getCurrency());
            case CAPTURED -> refundCapture(payment);
            case CREATED -> refundCreated(payment, request.bookingId());
        };
    }

    /**
     * Not captured as far as we know, but the money may have been taken without us
     * getting the answer: read the order.
     */
    private Outcome refundCreated(Payment payment, UUID bookingId) {
        PayPalAnswer<PayPalOrder> read = paypal.getOrder(payment.getPaypalOrderId());
        if (!(read instanceof Ok<PayPalOrder>(PayPalOrder order))) {
            if (read instanceof HttpError<PayPalOrder>(int status, _, _) && status == 404) {
                return close(payment, bookingId);
            }
            return new Unavailable(null);
        }
        PayPalOrder.Capture capture = order.capture();
        if (capture == null) {
            return close(payment, bookingId);
        }
        String status = capture.status() == null ? "" : capture.status();
        switch (status) {
            case "COMPLETED" -> {
                if (capture.id() != null) {
                    // Saved even if the refund below fails: the transaction commits either way.
                    if (payment.getBookingId() == null) {
                        payment.attachBooking(bookingId, now());
                    }
                    payment.markCaptured(capture.id(), paidWith(payment, order), now());
                    return refundCapture(payment);
                }
            }
            case "REFUNDED", "PARTIALLY_REFUNDED" -> {
                payment.markRefunded(capture.id(), now());
                return new Refunded(payment.getAmount(), payment.getCurrency());
            }
            case "DECLINED", "FAILED" -> {
                return close(payment, bookingId);
            }
            default -> {
                // PENDING or unknown, below
            }
        }
        log.warn("Payment {}: refund waits, PayPal capture status {}", payment.getId(), capture.status());
        return new Unavailable(PaymentUnavailableException.PAYPAL_PROCESSING);
    }

    private Outcome close(Payment payment, UUID bookingId) {
        payment.markClosed(bookingId, now());
        return new Closed(payment.getCurrency());
    }

    /** The refund table. */
    private Outcome refundCapture(Payment payment) {
        PayPalAnswer<PayPalRefund> answer = paypal.refundCapture(payment.getPaypalCaptureId(),
                payment.getId() + "-refund");
        switch (answer) {
            case Ok<PayPalRefund>(PayPalRefund refund) when "COMPLETED".equals(refund.status())
                    || "PENDING".equals(refund.status()) -> {
                log.info("Payment {} refunded: refund {} {}", payment.getId(), refund.id(), refund.status());
                payment.markRefunded(null, now());
                return new Refunded(payment.getAmount(), payment.getCurrency());
            }
            case HttpError<PayPalRefund>(int status, String issue, _) when status == 422
                    && "CAPTURE_FULLY_REFUNDED".equals(issue) -> {
                payment.markRefunded(null, now());
                return new Refunded(payment.getAmount(), payment.getCurrency());
            }
            case Ok<PayPalRefund>(PayPalRefund refund) ->
                log.warn("Payment {}: refund not done, PayPal refund status {}", payment.getId(), refund.status());
            case HttpError<PayPalRefund>(int status, String issue, String debugId) ->
                log.warn("Payment {}: refund not done, PayPal {}, debug_id {}, issue {}", payment.getId(), status,
                        debugId, issue);
            case PayPalAnswer.NoAnswer<PayPalRefund>() ->
                log.warn("Payment {}: refund not done, PayPal did not answer", payment.getId());
        }
        return new Unavailable(null);
    }

    private Instant now() {
        return clock.instant();
    }
}
