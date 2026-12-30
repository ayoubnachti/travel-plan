package com.travelplan.booking.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.client.RestClient;

/**
 * The two internal routes of {@code payment} (docs/contracts.md section 5):
 * capture and refund. Built by RemoteClientsConfig on its own load-balanced
 * builder (4 s read timeout), and the caller's token is forwarded like for
 * travel and user.
 * <p>
 * <b>Never throws.</b> Every call ends with one of four answers:
 * <table>
 * <tr>
 * <th>payment answers</th>
 * <th>{@link Answer}</th>
 * </tr>
 * <tr>
 * <td>200 with a readable body</td>
 * <td>{@link Done}</td>
 * </tr>
 * <tr>
 * <td>402</td>
 * <td>{@link Refused}</td>
 * </tr>
 * <tr>
 * <td>404 or 409 with a ProblemDetail that has a {@code detail}</td>
 * <td>{@link NotPossible}</td>
 * </tr>
 * <tr>
 * <td>anything else: another status, a 404 or 409 without a readable
 * {@code detail}, an unreadable 200, a timeout, no live replica, any
 * exception</td>
 * <td>{@link NoAnswer}</td>
 * </tr>
 * </table>
 * A bare 404 or 409 does not come from payment (all of its 404s and 409s have a
 * {@code detail}). "Not possible" makes booking delete the booking, and on a
 * retry the money may already be taken: when in doubt, the booking stays
 * {@code PENDING}.
 */
public class PaymentApi {

    private static final Logger log = LoggerFactory.getLogger(PaymentApi.class);
    private static final Set<String> PAID_WITH = Set.of("PAYPAL", "CARD");
    private static final Set<String> REFUND_STATUSES = Set.of("REFUNDED", "CLOSED");

    private final RestClient http;

    /**
     * @param builder
     *            a builder with the request factory already set (timeouts): it is
     *            cloned, never changed
     */
    public PaymentApi(RestClient.Builder builder, String url) {
        this.http = builder.clone().baseUrl(url).build();
    }

    /** What payment said, for one call. */
    public sealed interface Answer<T> {
    }

    /** 200 with a readable body. */
    public record Done<T>(T body) implements Answer<T> {
    }

    /** 402: PayPal refused, the payment can't be used again. */
    public record Refused<T>(String detail) implements Answer<T> {
    }

    /** 404 or 409 with payment's {@code detail}: the payment can't be used here. */
    public record NotPossible<T>(int status, String detail) implements Answer<T> {
    }

    /** We don't know what happened. {@code reason} is for the logs only. */
    public record NoAnswer<T>(String reason) implements Answer<T> {
    }

    /** Body of {@code POST /internal/payments/{id}/capture}. */
    public record CaptureRequest(UUID bookingId, UUID userId, UUID travelId, BigDecimal amount) {
    }

    /** 200 of the capture: {@code status} is always {@code CAPTURED}. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Captured(String status, BigDecimal amount, String currency, String paidWith) {
    }

    record RefundRequest(UUID bookingId) {
    }

    /**
     * 200 of the refund: {@code REFUNDED} with the amount, or {@code CLOSED} with
     * 0; both include the payment currency.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Refunded(String status, BigDecimal amount, String currency) {
    }

    public Answer<Captured> capture(UUID paymentId, CaptureRequest request) {
        return post("/internal/payments/{id}/capture", paymentId, request, Captured.class,
                c -> "CAPTURED".equals(c.status())
                        && c.amount() != null
                        && c.currency() != null
                        && !c.currency().isBlank()
                        && PAID_WITH.contains(c.paidWith()));
    }

    public Answer<Refunded> refund(UUID paymentId, UUID bookingId) {
        return post("/internal/payments/{id}/refund", paymentId, new RefundRequest(bookingId), Refunded.class,
                r -> REFUND_STATUSES.contains(r.status())
                        && r.amount() != null
                        && r.currency() != null
                        && !r.currency().isBlank());
    }

    private <T> Answer<T> post(String path, UUID paymentId, Object body, Class<T> type, Predicate<T> readable) {
        Answer<T> answer;
        try {
            answer = http.post().uri(path, paymentId).contentType(MediaType.APPLICATION_JSON).body(body).exchange(
                    (request, response) -> read(response.getStatusCode(), type, readable, response::bodyTo), false);
        } catch (RuntimeException e) {
            // Connection refused, timeout (DependencyUnavailableException from the
            // interceptor), no live replica, or anything else: we don't know.
            answer = new NoAnswer<>(e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        if (answer instanceof NoAnswer<T>(String reason) && log.isWarnEnabled()) {
            log.warn("payment {} {}: no answer ({})", path.substring(path.lastIndexOf('/') + 1), paymentId, reason);
        }
        return answer;
    }

    /** Reads a body as a type: the response's {@code bodyTo}. */
    @FunctionalInterface
    interface BodyReader {
        <B> B read(Class<B> type) throws java.io.IOException;
    }

    private static <T> Answer<T> read(HttpStatusCode status, Class<T> type, Predicate<T> readable, BodyReader body) {
        try {
            if (status.isSameCodeAs(HttpStatus.OK)) {
                T value = body.read(type);
                return value != null && readable.test(value)
                        ? new Done<>(value)
                        : new NoAnswer<>("200 with an unreadable body");
            }
            if (status.isSameCodeAs(HttpStatus.PAYMENT_REQUIRED)) {
                return new Refused<>(detail(body));
            }
            if (status.isSameCodeAs(HttpStatus.NOT_FOUND) || status.isSameCodeAs(HttpStatus.CONFLICT)) {
                String detail = detail(body);
                return detail == null
                        ? new NoAnswer<>(status.value() + " without a ProblemDetail detail")
                        : new NotPossible<>(status.value(), detail);
            }
            return new NoAnswer<>("status " + status.value());
        } catch (Exception e) {
            return new NoAnswer<>(status.value() + " with an unreadable body: " + e.getMessage());
        }
    }

    /** The ProblemDetail's {@code detail}, or null when there is none. */
    private static String detail(BodyReader body) {
        try {
            ProblemDetail problem = body.read(ProblemDetail.class);
            String detail = problem == null ? null : problem.getDetail();
            return detail == null || detail.isBlank() ? null : detail;
        } catch (Exception _) {
            return null;
        }
    }
}
