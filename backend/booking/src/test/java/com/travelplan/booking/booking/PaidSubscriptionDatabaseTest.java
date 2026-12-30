package com.travelplan.booking.booking;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.travelplan.booking.client.PaymentApi;
import com.travelplan.booking.client.PaymentApi.CaptureRequest;
import com.travelplan.booking.client.PaymentApi.Captured;
import com.travelplan.booking.client.PaymentApi.Done;
import com.travelplan.booking.client.PaymentApi.NoAnswer;
import com.travelplan.booking.client.PaymentApi.Refunded;
import com.travelplan.booking.client.PaymentApi.Refused;
import com.travelplan.booking.client.TravelApi;
import com.travelplan.booking.client.TravelApi.TravelInfo;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Subscribe with a payment and cancel with a refund against a real PostgreSQL
 * (TP-105): the seats lock, the "only if still PENDING" updates and the
 * {@code amount_due} column. {@code payment} and {@code travel} are mocked.
 */
@SpringBootTest(properties = {"eureka.client.register-with-eureka=false", "eureka.client.fetch-registry=false",
        "spring.cloud.vault.enabled=false", "spring.config.on-not-found=ignore",
        // No RabbitMQ in these tests.
        "spring.rabbitmq.listener.simple.auto-startup=false"})
@Testcontainers
class PaidSubscriptionDatabaseTest {

    private static final BigDecimal PRICE = new BigDecimal("499.00");
    private static final LocalDate START = LocalDate.now().plusDays(30);
    private static final UUID MANAGER = UUID.randomUUID();

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7");

    @MockitoBean
    private PaymentApi payments;

    @MockitoBean
    private TravelApi travels;

    @Autowired
    private BookingService service;

    @Autowired
    private BookingWriter writer;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void paidGivesConfirmedWithTheAmountsSavedAndOnePlaceTaken() {
        UUID travelId = travel(5, PRICE);
        UUID traveler = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        captureDone(paymentId, "CARD");

        Subscription result = service.add(traveler(traveler), travelId, null, paymentId);

        assertThat(result.result()).isEqualTo(Subscription.Result.CREATED);
        assertThat(row(result.booking().getId())).containsEntry("status", "CONFIRMED")
                .containsEntry("paid_with", "CARD").containsEntry("payment_id", paymentId).satisfies(row -> {
                    assertThat((BigDecimal) row.get("amount_paid")).isEqualByComparingTo(PRICE);
                    assertThat((BigDecimal) row.get("amount_due")).isEqualByComparingTo(PRICE);
                });
        assertThat(booked(travelId)).isEqualTo(1);
    }

    @Test
    void refusedLeavesNoRowNoPlaceTakenAndTheTravelerCanSubscribeAgain() {
        UUID travelId = travel(5, PRICE);
        UUID traveler = UUID.randomUUID();
        UUID refusedPayment = UUID.randomUUID();
        given(payments.capture(eq(refusedPayment), any())).willReturn(new Refused<>(null));
        Caller caller = traveler(traveler);

        assertThatThrownBy(() -> service.add(caller, travelId, null, refusedPayment))
                .isInstanceOf(PaymentRefusedException.class);

        assertThat(rowsOf(travelId)).isZero();
        assertThat(booked(travelId)).isZero();

        UUID newPayment = UUID.randomUUID();
        captureDone(newPayment, "PAYPAL");
        Subscription again = service.add(traveler(traveler), travelId, null, newPayment);

        assertThat(again.booking().getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(rowsOf(travelId)).isEqualTo(1);
        assertThat(booked(travelId)).isEqualTo(1);
    }

    @Test
    void noAnswerThenAResendGivesOneBookingOnePlace202Then200AndTheFirstPrice() {
        UUID travelId = travel(5, PRICE);
        UUID traveler = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        given(payments.capture(eq(paymentId), any())).willReturn(new NoAnswer<>("timeout"));

        Subscription first = service.add(traveler(traveler), travelId, null, paymentId);

        assertThat(first.result()).isEqualTo(Subscription.Result.PENDING);
        assertThat(first.booking().getStatus()).isEqualTo(BookingStatus.PENDING);
        assertThat(booked(travelId)).isEqualTo(1);

        // The travel's price changes in the meantime: the resend still sends 499.
        travelWith(travelId, 5, new BigDecimal("599.00"));
        given(payments.capture(eq(paymentId), any()))
                .willReturn(new Done<>(new Captured("CAPTURED", PRICE, "EUR", "PAYPAL")));

        Subscription resend = service.add(traveler(traveler), travelId, null, paymentId);

        assertThat(resend.result()).isEqualTo(Subscription.Result.RESENT);
        assertThat(resend.booking().getId()).isEqualTo(first.booking().getId());
        assertThat(resend.booking().getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(rowsOf(travelId)).isEqualTo(1);
        assertThat(booked(travelId)).isEqualTo(1);
        ArgumentCaptor<CaptureRequest> sent = ArgumentCaptor.forClass(CaptureRequest.class);
        verify(payments, times(2)).capture(eq(paymentId), sent.capture());
        assertThat(sent.getAllValues()).allSatisfy(request -> {
            assertThat(request.amount()).isEqualByComparingTo(PRICE);
            assertThat(request.bookingId()).isEqualTo(first.booking().getId());
        });
    }

    @Test
    void lastPlaceTwoTravelersAtOnceOneGetsItAndPaymentIsNeverCalledForTheOther() throws Exception {
        UUID travelId = travel(1, PRICE);
        UUID firstPayment = UUID.randomUUID();
        UUID secondPayment = UUID.randomUUID();
        captureDone(firstPayment, "PAYPAL");
        captureDone(secondPayment, "PAYPAL");

        List<Object> results = runAtOnce(() -> service.add(traveler(UUID.randomUUID()), travelId, null, firstPayment),
                () -> service.add(traveler(UUID.randomUUID()), travelId, null, secondPayment));

        assertThat(results).filteredOn(Subscription.class::isInstance).hasSize(1);
        assertThat(results).filteredOn(BookingConflictException.class::isInstance).singleElement()
                .extracting(e -> ((Exception) e).getMessage()).isEqualTo("This travel is full (capacity 1).");
        Subscription winner = (Subscription) results.stream().filter(Subscription.class::isInstance).findFirst()
                .orElseThrow();
        UUID loser = winner.booking().getPaymentId().equals(firstPayment) ? secondPayment : firstPayment;
        verify(payments, never()).capture(eq(loser), any());
        verify(payments).capture(eq(winner.booking().getPaymentId()), any());
        assertThat(booked(travelId)).isEqualTo(1);
        assertThat(rowsOf(travelId)).isEqualTo(1);
    }

    @Test
    void theSameRequestTwiceAtOnceGivesOneBookingOnePlace() throws Exception {
        UUID travelId = travel(5, PRICE);
        UUID traveler = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        // Each capture waits until the other request is in its capture too: the two
        // requests overlap for sure, with the booking still PENDING for both.
        CountDownLatch bothCapturing = new CountDownLatch(2);
        given(payments.capture(eq(paymentId), any())).willAnswer(call -> {
            bothCapturing.countDown();
            if (!bothCapturing.await(10, SECONDS)) {
                throw new AssertionError("The two requests did not capture at the same time.");
            }
            return new Done<>(new Captured("CAPTURED", PRICE, "EUR", "PAYPAL"));
        });

        List<Object> results = runAtOnce(() -> service.add(traveler(traveler), travelId, null, paymentId),
                () -> service.add(traveler(traveler), travelId, null, paymentId));

        assertThat(results).allSatisfy(result -> assertThat(result).isInstanceOf(Subscription.class));
        assertThat(results).extracting(result -> ((Subscription) result).result())
                .containsExactlyInAnyOrder(Subscription.Result.CREATED, Subscription.Result.RESENT);
        assertThat(results).extracting(result -> ((Subscription) result).booking().getStatus())
                .containsOnly(BookingStatus.CONFIRMED);
        assertThat(rowsOf(travelId)).isEqualTo(1);
        assertThat(booked(travelId)).isEqualTo(1);
    }

    @Test
    void cancelledDuringTheCaptureAsksForTheRefundAndFreesThePlaceOnce() {
        UUID travelId = travel(5, PRICE);
        writer.add(travels.get(travelId), UUID.randomUUID()); // someone else keeps a place
        UUID traveler = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        given(payments.capture(eq(paymentId), any())).willAnswer(call -> {
            CaptureRequest request = call.getArgument(1);
            writer.cancel(request.bookingId(), travelId); // a cancel, or travel.deleted, meanwhile
            return new Done<>(new Captured("CAPTURED", PRICE, "EUR", "PAYPAL"));
        });
        given(payments.refund(eq(paymentId), any())).willReturn(new Done<>(new Refunded("REFUNDED", PRICE, "EUR")));
        Caller caller = traveler(traveler);

        assertThatThrownBy(() -> service.add(caller, travelId, null, paymentId))
                .isInstanceOf(BookingConflictException.class).hasMessage("This booking was cancelled.");

        verify(payments).refund(eq(paymentId), any());
        assertThat(booked(travelId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM bookings WHERE payment_id = ?", String.class, paymentId))
                .isEqualTo("CANCELLED");
    }

    @Test
    void refundWithoutAnAnswerChangesNeitherTheBookingNorThePlace() {
        UUID travelId = travel(5, PRICE);
        UUID traveler = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        captureDone(paymentId, "CARD");
        Booking booking = service.add(traveler(traveler), travelId, null, paymentId).booking();
        given(payments.refund(paymentId, booking.getId())).willReturn(new NoAnswer<>("timeout"));
        Caller caller = traveler(traveler);
        UUID bookingId = booking.getId();

        assertThatThrownBy(() -> service.cancel(caller, bookingId)).isInstanceOf(RefundFailedException.class);

        assertThat(row(booking.getId())).containsEntry("status", "CONFIRMED").containsEntry("cancelled_at", null)
                .containsEntry("paid_with", "CARD");
        assertThat(booked(travelId)).isEqualTo(1);
    }

    @Test
    void refundDoneCancelsFreesThePlaceAndKeepsWhatWasPaid() {
        UUID travelId = travel(5, PRICE);
        UUID traveler = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        captureDone(paymentId, "CARD");
        Booking booking = service.add(traveler(traveler), travelId, null, paymentId).booking();
        given(payments.refund(paymentId, booking.getId()))
                .willReturn(new Done<>(new Refunded("REFUNDED", PRICE, "EUR")));

        service.cancel(traveler(traveler), booking.getId());
        service.cancel(traveler(traveler), booking.getId()); // again: 204, no second refund

        assertThat(row(booking.getId())).containsEntry("status", "CANCELLED").containsEntry("paid_with", "CARD")
                .satisfies(row -> assertThat((BigDecimal) row.get("amount_paid")).isEqualByComparingTo(PRICE));
        assertThat(booked(travelId)).isZero();
        verify(payments, times(1)).refund(paymentId, booking.getId());
    }

    private UUID travel(int capacity, BigDecimal price) {
        UUID travelId = UUID.randomUUID();
        travelWith(travelId, capacity, price);
        return travelId;
    }

    private void travelWith(UUID travelId, int capacity, BigDecimal price) {
        given(travels.get(travelId)).willReturn(
                new TravelInfo(travelId, "Desert week", START, START.plusDays(6), capacity, MANAGER, 1, price));
    }

    private void captureDone(UUID paymentId, String paidWith) {
        given(payments.capture(eq(paymentId), any()))
                .willReturn(new Done<>(new Captured("CAPTURED", PRICE, "EUR", paidWith)));
    }

    private static Caller traveler(UUID id) {
        return new Caller(id, "TRAVELER");
    }

    /**
     * Runs the calls together after a latch.
     *
     * @return each call's result, or the exception it threw
     */
    @SafeVarargs
    private static List<Object> runAtOnce(Callable<Object>... calls) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Object>> futures = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(calls.length)) {
            for (Callable<Object> call : calls) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return call.call();
                }));
            }
            start.countDown();
            List<Object> results = new ArrayList<>();
            for (Future<Object> future : futures) {
                try {
                    results.add(future.get(30, SECONDS));
                } catch (ExecutionException e) {
                    results.add(e.getCause());
                }
            }
            return results;
        }
    }

    private Map<String, Object> row(UUID bookingId) {
        return jdbc.queryForMap("SELECT * FROM bookings WHERE id = ?", bookingId);
    }

    private int rowsOf(UUID travelId) {
        return jdbc.queryForObject("SELECT count(*) FROM bookings WHERE travel_id = ?", Integer.class, travelId);
    }

    private int booked(UUID travelId) {
        return jdbc.queryForObject("SELECT booked FROM travel_seats WHERE travel_id = ?", Integer.class, travelId);
    }
}
