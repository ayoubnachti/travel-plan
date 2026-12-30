package com.travelplan.booking.booking;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.travelplan.booking.client.DependencyUnavailableException;
import com.travelplan.booking.client.RemoteNotFoundException;
import com.travelplan.booking.messaging.outbox.BookingEventRepublisher;
import com.travelplan.booking.security.TestSecurity;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Every status of the bookings API (ADR-020): 200/201/204, 400, 401, 403, 404,
 * 409, 503. The service is mocked; its rules are tested in BookingServiceTest
 * and BookingWriterTest.
 */
@WebMvcTest(controllers = {BookingController.class, InternalBookingController.class}, properties = {
        "spring.cloud.vault.enabled=false", "spring.config.on-not-found=ignore"})
@Import(TestSecurity.class)
class BookingControllerTest {

    private static final UUID TRAVEL = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID USER = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final String VALID_ADD = "{\"travelId\":\"" + TRAVEL + "\",\"userId\":\"" + USER + "\"}";
    private static final String SUBSCRIBE = "{\"travelId\":\"" + TRAVEL + "\"}";
    /** The {@code sub} of every TestSecurity token. */
    private static final UUID CALLER = UUID.fromString("8b0d3f2e-5d55-4c39-9f5c-0d6f3c1f1a11");
    private static final Caller ADMIN = new Caller(CALLER, "ADMIN");

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private BookingService service;
    @MockitoBean
    private BookingEventRepublisher republisher;

    private final Booking booking = new Booking(TRAVEL, USER);

    @Test
    void adminCanRequestEventRepublishAndReceivesAcceptedCount() throws Exception {
        org.mockito.BDDMockito.given(republisher.republish()).willReturn(12);

        admin(post("/api/bookings/republish")).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.published").value(12));
    }

    @Test
    void travelerCannotRequestEventRepublish() throws Exception {
        expectProblem(as("TRAVELER", post("/api/bookings/republish")), 403);
    }

    // --- add

    @Test
    void addGives201WithLocation() throws Exception {
        given(service.add(ADMIN, TRAVEL, USER, null)).willReturn(Subscription.created(booking));

        admin(post("/api/bookings").content(VALID_ADD)).andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/bookings/" + booking.getId()))
                .andExpect(jsonPath("$.id").value(booking.getId().toString()))
                .andExpect(jsonPath("$.travelId").value(TRAVEL.toString()))
                .andExpect(jsonPath("$.userId").value(USER.toString()))
                .andExpect(jsonPath("$.status").value("CONFIRMED")).andExpect(jsonPath("$.amountPaid").value(0))
                .andExpect(jsonPath("$.paidWith").isEmpty()).andExpect(jsonPath("$.paymentId").isEmpty())
                .andExpect(jsonPath("$.cancelledAt").isEmpty());
    }

    /** Without userId: subscribe myself, as the token's user, whatever the role. */
    @Test
    void subscribeMyselfPassesTheCallerFromTheToken() throws Exception {
        for (String role : List.of("TRAVELER", "TRAVEL_MANAGER", "ADMIN")) {
            Booking mine = new Booking(TRAVEL, CALLER);
            given(service.add(new Caller(CALLER, role), TRAVEL, null, null)).willReturn(Subscription.created(mine));

            as(role, post("/api/bookings").content(SUBSCRIBE)).andExpect(status().isCreated())
                    .andExpect(jsonPath("$.userId").value(CALLER.toString()));
        }
    }

    @Test
    void userIdFromSomeoneWhoIsNotAdminGives403() throws Exception {
        Caller traveler = new Caller(CALLER, "TRAVELER");
        given(service.add(traveler, TRAVEL, USER, null))
                .willThrow(new BookingForbiddenException("Only an ADMIN can add another traveler."));

        expectProblem(as("TRAVELER", post("/api/bookings").content(VALID_ADD)), 403)
                .andExpect(jsonPath("$.detail").value("Only an ADMIN can add another traveler."));
    }

    @Test
    void missingOrBadFieldsGive400() throws Exception {
        String[] bodies = {"{\"userId\":\"" + USER + "\"}", VALID_ADD.replace(TRAVEL.toString(), "not-a-uuid"),
                "{not json"};
        for (String body : bodies) {
            expectProblem(admin(post("/api/bookings").content(body)), 400);
        }
    }

    @Test
    void unknownTravelGives404() throws Exception {
        given(service.add(ADMIN, TRAVEL, USER, null))
                .willThrow(new RemoteNotFoundException("travel", TRAVEL.toString()));

        expectProblem(admin(post("/api/bookings").content(VALID_ADD)), 404)
                .andExpect(jsonPath("$.detail").value("No travel with id " + TRAVEL + "."));
    }

    @Test
    void unknownUserGives404() throws Exception {
        given(service.add(ADMIN, TRAVEL, USER, null)).willThrow(new RemoteNotFoundException("user", USER.toString()));

        expectProblem(admin(post("/api/bookings").content(VALID_ADD)), 404)
                .andExpect(jsonPath("$.detail").value("No user with id " + USER + "."));
    }

    @Test
    void fullTravelGives409WithTheServiceMessage() throws Exception {
        given(service.add(ADMIN, TRAVEL, USER, null))
                .willThrow(new BookingConflictException("This travel is full (capacity 5)."));

        expectProblem(admin(post("/api/bookings").content(VALID_ADD)), 409)
                .andExpect(jsonPath("$.detail").value("This travel is full (capacity 5)."));
    }

    @Test
    void uniqueConstraintGives409() throws Exception {
        given(service.add(ADMIN, TRAVEL, USER, null))
                .willThrow(new DataIntegrityViolationException("bookings_active_travel_user_key"));

        expectProblem(admin(post("/api/bookings").content(VALID_ADD)), 409)
                .andExpect(jsonPath("$.detail").value("This traveler is already subscribed to this travel."));
    }

    @Test
    void travelServiceDownGives503() throws Exception {
        given(service.add(ADMIN, TRAVEL, USER, null))
                .willThrow(new DependencyUnavailableException("travel", new IllegalStateException("no instance")));

        expectProblem(admin(post("/api/bookings").content(VALID_ADD)), 503).andExpect(jsonPath("$.detail")
                .value("The travel service is not available right now. Try again in a few seconds."));
    }

    // --- subscribe with a payment (L7)

    private static final UUID PAYMENT = UUID.fromString("5e4d3c2b-1a09-4876-9543-210fedcba987");
    private static final String PAY = "{\"travelId\":\"" + TRAVEL + "\",\"paymentId\":\"" + PAYMENT + "\"}";
    private static final Caller TRAVELER = new Caller(CALLER, "TRAVELER");

    @Test
    void paidAndConfirmedGives201WithLocationAndNeverTheAmountDue() throws Exception {
        Booking paid = confirmed(Booking.pending(TRAVEL, CALLER, PAYMENT, new BigDecimal("499.00")));
        given(service.add(TRAVELER, TRAVEL, null, PAYMENT)).willReturn(Subscription.created(paid));

        as("TRAVELER", post("/api/bookings").content(PAY)).andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/bookings/" + paid.getId()))
                .andExpect(jsonPath("$.status").value("CONFIRMED")).andExpect(jsonPath("$.amountPaid").value(499.0))
                .andExpect(jsonPath("$.paidWith").value("CARD"))
                .andExpect(jsonPath("$.paymentId").value(PAYMENT.toString()))
                .andExpect(jsonPath("$.amountDue").doesNotExist()).andExpect(jsonPath("$.amount_due").doesNotExist());
    }

    @Test
    void resendOfAConfirmedPaymentGives200WithoutLocation() throws Exception {
        Booking paid = confirmed(Booking.pending(TRAVEL, CALLER, PAYMENT, new BigDecimal("499.00")));
        given(service.add(TRAVELER, TRAVEL, null, PAYMENT))
                .willReturn(new Subscription(paid, Subscription.Result.RESENT));

        as("TRAVELER", post("/api/bookings").content(PAY)).andExpect(status().isOk())
                .andExpect(header().doesNotExist("Location")).andExpect(jsonPath("$.id").value(paid.getId().toString()))
                .andExpect(jsonPath("$.amountDue").doesNotExist());
    }

    @Test
    void paymentNotAnsweringGives202WithThePendingBooking() throws Exception {
        Booking pending = Booking.pending(TRAVEL, CALLER, PAYMENT, new BigDecimal("499.00"));
        given(service.add(TRAVELER, TRAVEL, null, PAYMENT))
                .willReturn(new Subscription(pending, Subscription.Result.PENDING));

        as("TRAVELER", post("/api/bookings").content(PAY)).andExpect(status().isAccepted())
                .andExpect(header().doesNotExist("Location")).andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.amountPaid").value(0)).andExpect(jsonPath("$.paidWith").isEmpty())
                .andExpect(jsonPath("$.amountDue").doesNotExist());
    }

    @Test
    void userIdAndPaymentIdTogetherGive400() throws Exception {
        String both = "{\"travelId\":\"" + TRAVEL + "\",\"userId\":\"" + USER + "\",\"paymentId\":\"" + PAYMENT + "\"}";
        given(service.add(TRAVELER, TRAVEL, USER, PAYMENT))
                .willThrow(new BookingBadRequestException("Send userId or paymentId, not both."));

        expectProblem(as("TRAVELER", post("/api/bookings").content(both)), 400)
                .andExpect(jsonPath("$.detail").value("Send userId or paymentId, not both."));
    }

    @Test
    void badPaymentIdGives400() throws Exception {
        expectProblem(as("TRAVELER", post("/api/bookings").content(PAY.replace(PAYMENT.toString(), "nope"))), 400);
    }

    @Test
    void refusedPaymentGives402() throws Exception {
        given(service.add(TRAVELER, TRAVEL, null, PAYMENT)).willThrow(new PaymentRefusedException(null));

        expectProblem(as("TRAVELER", post("/api/bookings").content(PAY)), 402)
                .andExpect(jsonPath("$.detail").value("The payment was refused. Start again with a new payment."));
    }

    @Test
    void unknownPaymentGives404() throws Exception {
        given(service.add(TRAVELER, TRAVEL, null, PAYMENT)).willThrow(PaymentNotFoundException.unknown(PAYMENT));

        expectProblem(as("TRAVELER", post("/api/bookings").content(PAY)), 404)
                .andExpect(jsonPath("$.detail").value("Payment '" + PAYMENT + "' was not found."));
    }

    @Test
    void paymentNotPossibleGives409WithPaymentsDetail() throws Exception {
        given(service.add(TRAVELER, TRAVEL, null, PAYMENT)).willThrow(new BookingConflictException(
                "This payment is not approved yet. Approve it in PayPal, then try again."));

        expectProblem(as("TRAVELER", post("/api/bookings").content(PAY)), 409).andExpect(
                jsonPath("$.detail").value("This payment is not approved yet. Approve it in PayPal, then try again."));
    }

    @Test
    void paymentIdUniqueConstraintGives409PaymentAlreadyUsed() throws Exception {
        given(service.add(TRAVELER, TRAVEL, null, PAYMENT)).willThrow(new DataIntegrityViolationException(
                "duplicate key value violates unique constraint \"bookings_payment_id_key\""));

        expectProblem(as("TRAVELER", post("/api/bookings").content(PAY)), 409)
                .andExpect(jsonPath("$.detail").value("This payment was already used."));
    }

    @Test
    void refundNotGoingThroughGives503AndTheCancelText() throws Exception {
        UUID id = UUID.randomUUID();
        willThrow(new RefundFailedException()).given(service).cancel(TRAVELER, id);

        expectProblem(as("TRAVELER", delete("/api/bookings/" + id)), 503).andExpect(
                jsonPath("$.detail").value("The refund did not go through. Nothing was cancelled: try again."));
    }

    private static Booking confirmed(Booking booking) {
        ReflectionTestUtils.setField(booking, "status", BookingStatus.CONFIRMED);
        ReflectionTestUtils.setField(booking, "amountPaid", new BigDecimal("499.00"));
        ReflectionTestUtils.setField(booking, "paidWith", PaidWith.CARD);
        return booking;
    }

    // --- get, list

    @Test
    void getGives200Or404() throws Exception {
        given(service.get(ADMIN, booking.getId())).willReturn(booking);
        admin(get("/api/bookings/" + booking.getId())).andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(USER.toString()));

        UUID unknown = UUID.randomUUID();
        given(service.get(ADMIN, unknown)).willThrow(new BookingNotFoundException(unknown));
        expectProblem(admin(get("/api/bookings/" + unknown)), 404);
    }

    @Test
    void listForTravelGives200() throws Exception {
        given(service.listForTravel(ADMIN, TRAVEL)).willReturn(List.of(booking));

        admin(get("/api/bookings").param("travelId", TRAVEL.toString())).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(booking.getId().toString()));
    }

    @Test
    void listWithoutOrWithBadTravelIdGives400() throws Exception {
        expectProblem(admin(get("/api/bookings")), 400);
        expectProblem(admin(get("/api/bookings").param("travelId", "abc")), 400);
    }

    // --- cancel

    @Test
    void cancelGives204ForEveryRoleWithTheCallerFromTheToken() throws Exception {
        for (String role : List.of("TRAVELER", "TRAVEL_MANAGER", "ADMIN")) {
            as(role, delete("/api/bookings/" + booking.getId())).andExpect(status().isNoContent());

            verify(service).cancel(new Caller(CALLER, role), booking.getId());
        }
    }

    @Test
    void cancelUnknownGives404() throws Exception {
        UUID unknown = UUID.randomUUID();
        willThrow(new BookingNotFoundException(unknown)).given(service).cancel(ADMIN, unknown);

        expectProblem(admin(delete("/api/bookings/" + unknown)), 404);
    }

    @Test
    void cancelNotYoursGives403AndTooLateGives409() throws Exception {
        Caller traveler = new Caller(CALLER, "TRAVELER");
        UUID other = UUID.randomUUID();
        willThrow(new BookingForbiddenException("This booking is not yours.")).given(service).cancel(traveler, other);
        willThrow(new BookingConflictException("Too late to cancel.")).given(service).cancel(traveler, booking.getId());

        expectProblem(as("TRAVELER", delete("/api/bookings/" + other)), 403);
        expectProblem(as("TRAVELER", delete("/api/bookings/" + booking.getId())), 409);
    }

    @Test
    void cancelWithABadIdGives400() throws Exception {
        expectProblem(admin(delete("/api/bookings/not-a-uuid")), 400);
    }

    // --- security

    @Test
    void noTokenGives401() throws Exception {
        expectProblem(mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON).content(VALID_ADD)),
                401);
    }

    @Test
    void travelerTokenGives403() throws Exception {
        String token = TestSecurity.token("TRAVELER");
        expectProblem(mvc.perform(
                get("/api/bookings").param("travelId", TRAVEL.toString()).header("Authorization", "Bearer " + token)),
                403);
    }

    // --- part B: read routes

    @Test
    void getOneBookingIsOpenToEveryRoleWithTheCallerFromTheToken() throws Exception {
        for (String role : List.of("TRAVELER", "TRAVEL_MANAGER", "ADMIN")) {
            given(service.get(new Caller(CALLER, role), booking.getId())).willReturn(booking);

            as(role, get("/api/bookings/" + booking.getId())).andExpect(status().isOk());
        }
    }

    @Test
    void getOneBookingNotYoursGives403() throws Exception {
        given(service.get(new Caller(CALLER, "TRAVELER"), booking.getId()))
                .willThrow(new BookingForbiddenException("This booking is not yours."));

        expectProblem(as("TRAVELER", get("/api/bookings/" + booking.getId())), 403);
    }

    @Test
    void subscriberListIsOpenToManagersWithTheCaller() throws Exception {
        Caller manager = new Caller(CALLER, "TRAVEL_MANAGER");
        given(service.listForTravel(manager, TRAVEL)).willReturn(List.of(booking));

        as("TRAVEL_MANAGER", get("/api/bookings").param("travelId", TRAVEL.toString())).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(booking.getId().toString()));

        UUID other = UUID.randomUUID();
        given(service.listForTravel(manager, other))
                .willThrow(new BookingForbiddenException("This travel is not one of yours."));
        expectProblem(as("TRAVEL_MANAGER", get("/api/bookings").param("travelId", other.toString())), 403);
    }

    @Test
    void myTripsGivesTheBookingWithCanCancelAndTheTravelBlock() throws Exception {
        Caller traveler = new Caller(CALLER, "TRAVELER");
        UUID manager = UUID.randomUUID();
        MyTrip withCopy = new MyTrip(booking.getId(), TRAVEL, CALLER, booking.getCreatedAt(), BookingStatus.CONFIRMED,
                java.math.BigDecimal.ZERO, null, null, null, new MyTrip.Travel("Desert week",
                        java.time.LocalDate.of(2027, 1, 10), java.time.LocalDate.of(2027, 1, 16), manager),
                false);
        MyTrip noCopy = new MyTrip(UUID.randomUUID(), UUID.randomUUID(), CALLER, booking.getCreatedAt(),
                BookingStatus.CONFIRMED, java.math.BigDecimal.ZERO, null, null, null, null, false);
        given(service.myTrips(traveler)).willReturn(
                List.of(new BookingService.MyTripView(withCopy, true), new BookingService.MyTripView(noCopy, false)));

        as("TRAVELER", get("/api/bookings/me")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(booking.getId().toString()))
                .andExpect(jsonPath("$[0].status").value("CONFIRMED")).andExpect(jsonPath("$[0].canCancel").value(true))
                .andExpect(jsonPath("$[0].travel.title").value("Desert week"))
                .andExpect(jsonPath("$[0].travel.startDate").value("2027-01-10"))
                .andExpect(jsonPath("$[0].travel.endDate").value("2027-01-16"))
                .andExpect(jsonPath("$[0].travel.managerId").value(manager.toString()))
                .andExpect(jsonPath("$[1].canCancel").value(false)).andExpect(jsonPath("$[1].travel").isEmpty());
    }

    @Test
    void myTripsIsOpenToEveryRole() throws Exception {
        for (String role : List.of("TRAVELER", "TRAVEL_MANAGER", "ADMIN")) {
            given(service.myTrips(new Caller(CALLER, role))).willReturn(List.of());

            as(role, get("/api/bookings/me")).andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
        }
    }

    @Test
    void placesIsOpenToEveryRole() throws Exception {
        given(service.places(TRAVEL)).willReturn(new BookingService.Places(TRAVEL, 12, 4));

        for (String role : List.of("TRAVELER", "TRAVEL_MANAGER", "ADMIN")) {
            as(role, get("/api/bookings/places").param("travelId", TRAVEL.toString())).andExpect(status().isOk())
                    .andExpect(jsonPath("$.travelId").value(TRAVEL.toString()))
                    .andExpect(jsonPath("$.capacity").value(12)).andExpect(jsonPath("$.placesLeft").value(4));
        }
    }

    @Test
    void placesWithoutOrWithBadTravelIdGives400AndUnknownTravelGives404() throws Exception {
        expectProblem(as("TRAVELER", get("/api/bookings/places")), 400);
        expectProblem(as("TRAVELER", get("/api/bookings/places").param("travelId", "abc")), 400);
        UUID unknown = UUID.randomUUID();
        given(service.places(unknown)).willThrow(new RemoteNotFoundException("travel", unknown.toString()));
        expectProblem(as("TRAVELER", get("/api/bookings/places").param("travelId", unknown.toString())), 404);
    }

    @Test
    void internalActiveCountForManagersAndAdmin() throws Exception {
        given(service.activeCount(TRAVEL)).willReturn(3L);

        for (String role : List.of("TRAVEL_MANAGER", "ADMIN")) {
            as(role, get("/internal/bookings/active").param("travelId", TRAVEL.toString())).andExpect(status().isOk())
                    .andExpect(jsonPath("$.active").value(3));
        }
        expectProblem(as("TRAVELER", get("/internal/bookings/active").param("travelId", TRAVEL.toString())), 403);
        expectProblem(as("ADMIN", get("/internal/bookings/active")), 400);
    }

    @Test
    void internalActiveCountWithoutATokenGives401() throws Exception {
        expectProblem(mvc.perform(get("/internal/bookings/active").param("travelId", TRAVEL.toString())), 401);
    }

    @Test
    void pingStaysAdminOnly() throws Exception {
        for (String role : List.of("TRAVELER", "TRAVEL_MANAGER")) {
            expectProblem(as(role, get("/api/bookings/ping")), 403);
        }
    }

    private ResultActions admin(MockHttpServletRequestBuilder request) throws Exception {
        return as("ADMIN", request);
    }

    private ResultActions as(String role, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer " + TestSecurity.token(role))
                .contentType(MediaType.APPLICATION_JSON));
    }

    private static ResultActions expectProblem(ResultActions result, int status) throws Exception {
        return result.andExpect(status().is(status))
                .andExpect(header().string("Content-Type", containsString("application/problem+json")))
                .andExpect(jsonPath("$.status").value(status));
    }
}
