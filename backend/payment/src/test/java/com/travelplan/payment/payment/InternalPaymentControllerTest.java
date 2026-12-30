package com.travelplan.payment.payment;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.travelplan.payment.payment.InternalPaymentDtos.CaptureRequest;
import com.travelplan.payment.payment.InternalPaymentDtos.CaptureResponse;
import com.travelplan.payment.payment.InternalPaymentDtos.RefundRequest;
import com.travelplan.payment.payment.InternalPaymentDtos.RefundResponse;
import com.travelplan.payment.paypal.PayPalUnavailableException;
import com.travelplan.payment.security.TestSecurity;
import com.travelplan.payment.service.PaymentConflictException;
import com.travelplan.payment.service.PaymentNotFoundException;
import com.travelplan.payment.service.PaymentRefusedException;
import com.travelplan.payment.service.PaymentUnavailableException;
import com.travelplan.payment.service.SettlementService;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * {@code /internal/payments/{id}/capture} and {@code /refund} with the real
 * SecurityConfig: the contract's bodies, every error as ProblemDetail, and
 * every role allowed with a token.
 */
@WebMvcTest(controllers = InternalPaymentController.class, properties = {"spring.cloud.vault.enabled=false",
        "spring.config.on-not-found=ignore"})
@Import(TestSecurity.class)
class InternalPaymentControllerTest {

    private static final UUID PAYMENT = UUID.fromString("5e4d3c2b-1a09-4876-9543-210fedcba987");
    private static final UUID BOOKING = UUID.fromString("9d2f6c1a-5b7e-4c3d-9e8f-102938475665");
    private static final UUID USER = UUID.fromString("7b0c8a52-6f6e-4f0e-9a53-0f6f4b1c2d3e");
    private static final UUID TRAVEL = UUID.fromString("3f0d1c7e-1a52-4f7b-8a0e-5d2c9b7e6f10");
    private static final String CAPTURE_URL = "/internal/payments/" + PAYMENT + "/capture";
    private static final String REFUND_URL = "/internal/payments/" + PAYMENT + "/refund";
    private static final String CAPTURE_BODY = """
            {"bookingId":"%s","userId":"%s","travelId":"%s","amount":499.00}""".formatted(BOOKING, USER, TRAVEL);
    private static final String REFUND_BODY = """
            {"bookingId":"%s"}""".formatted(BOOKING);
    private static final String[] ROLES = {"TRAVELER", "TRAVEL_MANAGER", "ADMIN"};

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private SettlementService service;

    @Test
    void captureAnswersTheContractsBodyForEveryRole() throws Exception {
        given(service.capture(eq(PAYMENT), any()))
                .willReturn(new CaptureResponse(PaymentStatus.CAPTURED, new BigDecimal("499.00"), "EUR", PayMethod.CARD));

        for (String role : ROLES) {
            as(role, post(CAPTURE_URL).content(CAPTURE_BODY)).andExpect(status().isOk()).andExpect(content().json("""
                    {"status":"CAPTURED","amount":499.00,"currency":"EUR","paidWith":"CARD"}"""));
        }
        verify(service, org.mockito.Mockito.times(3)).capture(PAYMENT,
                new CaptureRequest(BOOKING, USER, TRAVEL, new BigDecimal("499.00")));
    }

    @Test
    void refundAnswersRefundedOrClosedForEveryRole() throws Exception {
        given(service.refund(PAYMENT, new RefundRequest(BOOKING)))
                .willReturn(new RefundResponse(PaymentStatus.REFUNDED, new BigDecimal("499.00"), "EUR"))
                .willReturn(new RefundResponse(PaymentStatus.CLOSED, BigDecimal.ZERO, "EUR"));

        as("TRAVELER", post(REFUND_URL).content(REFUND_BODY)).andExpect(status().isOk()).andExpect(content().json("""
                {"status":"REFUNDED","amount":499.00,"currency":"EUR"}"""));
        as("TRAVEL_MANAGER", post(REFUND_URL).content(REFUND_BODY)).andExpect(status().isOk())
                .andExpect(content().json("""
                        {"status":"CLOSED","amount":0,"currency":"EUR"}"""));
        as("ADMIN", post(REFUND_URL).content(REFUND_BODY)).andExpect(status().isOk());
    }

    @Test
    void refusedGives402() throws Exception {
        given(service.capture(any(), any())).willThrow(new PaymentRefusedException());

        expectProblem(as("TRAVELER", post(CAPTURE_URL).content(CAPTURE_BODY)), 402)
                .andExpect(jsonPath("$.detail").value("The payment was refused. Start again with a new payment."));
    }

    @Test
    void unknownPaymentGives404() throws Exception {
        given(service.capture(any(), any())).willThrow(new PaymentNotFoundException(PAYMENT));
        given(service.refund(any(), any())).willThrow(new PaymentNotFoundException(PAYMENT));

        expectProblem(as("TRAVELER", post(CAPTURE_URL).content(CAPTURE_BODY)), 404);
        expectProblem(as("TRAVELER", post(REFUND_URL).content(REFUND_BODY)), 404);
    }

    @Test
    void conflictGives409() throws Exception {
        given(service.capture(any(), any())).willThrow(new PaymentConflictException("not approved"));
        given(service.refund(any(), any())).willThrow(new PaymentConflictException("another booking"));

        expectProblem(as("TRAVELER", post(CAPTURE_URL).content(CAPTURE_BODY)), 409)
                .andExpect(jsonPath("$.detail").value("not approved"));
        expectProblem(as("TRAVELER", post(REFUND_URL).content(REFUND_BODY)), 409);
    }

    @Test
    void busyOrPayPalDownGives503() throws Exception {
        given(service.capture(any(), any()))
                .willThrow(new PaymentUnavailableException(PaymentUnavailableException.BUSY));
        given(service.refund(any(), any())).willThrow(new PayPalUnavailableException(null));

        expectProblem(as("TRAVELER", post(CAPTURE_URL).content(CAPTURE_BODY)), 503)
                .andExpect(jsonPath("$.detail").value(PaymentUnavailableException.BUSY));
        expectProblem(as("TRAVELER", post(REFUND_URL).content(REFUND_BODY)), 503)
                .andExpect(jsonPath("$.detail").value(PayPalUnavailableException.MESSAGE));
    }

    @Test
    void badBodiesOrIdsGive400() throws Exception {
        for (String body : List.of("""
                {"userId":"%s","travelId":"%s","amount":499}""".formatted(USER, TRAVEL), """
                {"bookingId":"%s","travelId":"%s","amount":499}""".formatted(BOOKING, TRAVEL), """
                {"bookingId":"%s","userId":"%s","amount":499}""".formatted(BOOKING, USER), """
                {"bookingId":"%s","userId":"%s","travelId":"%s"}""".formatted(BOOKING, USER, TRAVEL), """
                {"bookingId":"not-a-uuid","userId":"%s","travelId":"%s","amount":499}""".formatted(USER, TRAVEL),
                "{not json")) {
            expectProblem(as("TRAVELER", post(CAPTURE_URL).content(body)), 400);
        }
        expectProblem(as("TRAVELER", post(REFUND_URL).content("{}")), 400);
        expectProblem(as("TRAVELER", post("/internal/payments/not-a-uuid/capture").content(CAPTURE_BODY)), 400);
        expectProblem(as("TRAVELER", post("/internal/payments/not-a-uuid/refund").content(REFUND_BODY)), 400);
        verifyNoInteractions(service);
    }

    @Test
    void noTokenGives401() throws Exception {
        expectProblem(mvc.perform(post(CAPTURE_URL).contentType(MediaType.APPLICATION_JSON).content(CAPTURE_BODY)),
                401);
        expectProblem(mvc.perform(post(REFUND_URL).contentType(MediaType.APPLICATION_JSON).content(REFUND_BODY)), 401);
        verifyNoInteractions(service);
    }

    /** Opened by method and path: a GET on the same path stays ADMIN only. */
    @Test
    void otherMethodsStayAdminOnly() throws Exception {
        expectProblem(as("TRAVELER", get(CAPTURE_URL)), 403);
        expectProblem(as("TRAVEL_MANAGER", get(REFUND_URL)), 403);
        verifyNoInteractions(service);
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
