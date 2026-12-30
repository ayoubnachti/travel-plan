package com.travelplan.payment.payment;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.travelplan.payment.client.DependencyUnavailableException;
import com.travelplan.payment.client.RemoteNotFoundException;
import com.travelplan.payment.payment.PaymentDtos.CreatePaymentRequest;
import com.travelplan.payment.payment.PaymentDtos.PaymentConfigResponse;
import com.travelplan.payment.payment.PaymentDtos.PaymentResponse;
import com.travelplan.payment.paypal.PayPalUnavailableException;
import com.travelplan.payment.security.TestSecurity;
import com.travelplan.payment.service.PaymentConflictException;
import com.travelplan.payment.service.PaymentMethodService;
import com.travelplan.payment.service.PaymentService;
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
 * {@code /api/payments} with the real SecurityConfig: open to every role, 401
 * without a token, and {@code /api/payment-methods} still ADMIN only.
 */
@WebMvcTest(controllers = {PaymentController.class, PaymentMethodController.class}, properties = {
        "spring.cloud.vault.enabled=false", "spring.config.on-not-found=ignore"})
@Import(TestSecurity.class)
class PaymentControllerTest {

    private static final UUID USER = UUID.fromString("8b0d3f2e-5d55-4c39-9f5c-0d6f3c1f1a11"); // TestSecurity sub
    private static final UUID TRAVEL = UUID.fromString("3f0d1c7e-1a52-4f7b-8a0e-5d2c9b7e6f10");
    private static final UUID PAYMENT = UUID.fromString("5e4d3c2b-1a09-4876-9543-210fedcba987");
    private static final String CARD_BODY = """
            {"travelId":"%s","method":"CARD"}""".formatted(TRAVEL);
    private static final String[] ROLES = {"TRAVELER", "TRAVEL_MANAGER", "ADMIN"};

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private PaymentService service;

    @MockitoBean
    private PaymentMethodService methods;

    @Test
    void everyRoleCreatesAPaymentWith201AndNoLocation() throws Exception {
        given(service.create(eq(USER), any())).willReturn(new PaymentResponse(PAYMENT, TRAVEL, PayMethod.CARD,
                new BigDecimal("499.00"), "EUR", "5O190127TN364715T"));

        for (String role : ROLES) {
            as(role, post("/api/payments").content(CARD_BODY)).andExpect(status().isCreated())
                    .andExpect(header().doesNotExist("Location")).andExpect(jsonPath("$.id").value(PAYMENT.toString()))
                    .andExpect(jsonPath("$.travelId").value(TRAVEL.toString()))
                    .andExpect(jsonPath("$.method").value("CARD")).andExpect(jsonPath("$.amount").value(499.00))
                    .andExpect(jsonPath("$.currency").value("EUR"))
                    .andExpect(jsonPath("$.paypalOrderId").value("5O190127TN364715T"));
        }
    }

    @Test
    void userIsTheTokensSubjectAndAnAmountInTheBodyIsIgnored() throws Exception {
        given(service.create(any(), any()))
                .willReturn(new PaymentResponse(PAYMENT, TRAVEL, PayMethod.PAYPAL, BigDecimal.TEN, "EUR", "ORDER"));

        as("TRAVELER", post("/api/payments").content("""
                {"travelId":"%s","method":"PAYPAL","amount":0.01,"userId":"%s"}""".formatted(TRAVEL, PAYMENT)))
                .andExpect(status().isCreated());

        verify(service).create(USER, new CreatePaymentRequest(TRAVEL, PayMethod.PAYPAL));
    }

    @Test
    void everyRoleReadsTheConfig() throws Exception {
        given(service.config()).willReturn(
                new PaymentConfigResponse("test-client-id", "EUR", List.of(PayMethod.PAYPAL, PayMethod.CARD)));

        for (String role : ROLES) {
            as(role, get("/api/payments/config")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.clientId").value("test-client-id"))
                    .andExpect(jsonPath("$.currency").value("EUR")).andExpect(jsonPath("$.methods[0]").value("PAYPAL"))
                    .andExpect(jsonPath("$.methods[1]").value("CARD"));
        }
    }

    @Test
    void unknownTravelGives404() throws Exception {
        given(service.create(any(), any())).willThrow(new RemoteNotFoundException("travel", TRAVEL.toString()));

        expectProblem(as("TRAVELER", post("/api/payments").content(CARD_BODY)), 404);
    }

    @Test
    void ruleSayingNoGives409() throws Exception {
        given(service.create(any(), any()))
                .willThrow(new PaymentConflictException("Paying closes 3 days before the travel starts."));

        expectProblem(as("TRAVELER", post("/api/payments").content(CARD_BODY)), 409)
                .andExpect(jsonPath("$.detail").value("Paying closes 3 days before the travel starts."));
    }

    @Test
    void travelNotAnsweringGives503() throws Exception {
        given(service.create(any(), any())).willThrow(new DependencyUnavailableException("travel", null));

        expectProblem(as("TRAVELER", post("/api/payments").content(CARD_BODY)), 503);
    }

    @Test
    void payPalNotAnsweringGives503WithItsText() throws Exception {
        given(service.create(any(), any())).willThrow(new PayPalUnavailableException(null));

        expectProblem(as("TRAVELER", post("/api/payments").content(CARD_BODY)), 503).andExpect(
                jsonPath("$.detail").value("PayPal is not available right now. Try again in a few seconds."));
    }

    @Test
    void badBodiesGive400() throws Exception {
        for (String body : List.of("""
                {"travelId":"%s","method":"STRIPE"}""".formatted(TRAVEL), """
                {"method":"CARD"}""", """
                {"travelId":"%s"}""".formatted(TRAVEL), """
                {"travelId":"not-a-uuid","method":"CARD"}""", "{not json")) {
            expectProblem(as("TRAVELER", post("/api/payments").content(body)), 400);
        }
        verifyNoInteractions(service);
    }

    @Test
    void noTokenGives401() throws Exception {
        expectProblem(mvc.perform(get("/api/payments/config")), 401);
        expectProblem(mvc.perform(post("/api/payments").contentType(MediaType.APPLICATION_JSON).content(CARD_BODY)),
                401);
        verifyNoInteractions(service);
    }

    /** Only the two routes open, by method: the rest stays ADMIN only. */
    @Test
    void travelerStillGets403ElsewhereInThisService() throws Exception {
        expectProblem(as("TRAVELER", get("/api/payment-methods")), 403);
        expectProblem(as("TRAVEL_MANAGER", get("/api/payment-methods")), 403);
        expectProblem(as("TRAVELER", put("/api/payments").content(CARD_BODY)), 403);
        expectProblem(as("TRAVELER", get("/api/payments")), 403);
        verifyNoInteractions(service, methods);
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
