package com.travelplan.payment.payment;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.travelplan.payment.payment.PaymentMethodDtos.PaymentMethodResponse;
import com.travelplan.payment.security.TestSecurity;
import com.travelplan.payment.service.PaymentMethodConflictException;
import com.travelplan.payment.service.PaymentMethodNotFoundException;
import com.travelplan.payment.service.PaymentMethodService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@WebMvcTest(controllers = PaymentMethodController.class, properties = {"spring.cloud.vault.enabled=false",
        "spring.config.on-not-found=ignore"})
@Import(TestSecurity.class)
class PaymentMethodControllerTest {

    private static final UUID METHOD_ID = UUID.fromString("a7f13c12-ec9a-4f1a-8d25-7e3f6a4c2b10");

    private static final String VALID_STRIPE = """
            {"provider":"STRIPE","displayName":"Stripe","enabled":true}
            """;

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private PaymentMethodService service;

    private final PaymentMethodResponse stripe = new PaymentMethodResponse(METHOD_ID, PaymentProvider.STRIPE, "Stripe",
            false, true, Instant.parse("2026-12-17T12:00:00Z"), Instant.parse("2026-12-17T12:00:00Z"));

    @Test
    void createGives201AndStripeIsUnavailable() throws Exception {
        given(service.create(any())).willReturn(stripe);

        admin(post("/api/payment-methods").content(VALID_STRIPE)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.provider").value("STRIPE")).andExpect(jsonPath("$.available").value(false))
                .andExpect(jsonPath("$.enabled").value(true));

        verify(service).create(any());
    }

    @Test
    void createWithInvalidFieldsGives400() throws Exception {
        expectProblem(admin(post("/api/payment-methods").content("{not json")), 400);
        expectProblem(admin(post("/api/payment-methods")
                .content(VALID_STRIPE.replace("\"displayName\":\"Stripe\"", "\"displayName\":\"  \""))), 400);
        expectProblem(admin(post("/api/payment-methods")
                .content(VALID_STRIPE.replace("\"provider\":\"STRIPE\"", "\"provider\":\"BANK\""))), 400);
        expectProblem(admin(post("/api/payment-methods")
                .content(VALID_STRIPE.replace("\"provider\":\"STRIPE\"", "\"provider\":\"\""))), 400);
    }

    @Test
    void duplicateProviderGives409() throws Exception {
        given(service.create(any()))
                .willThrow(new PaymentMethodConflictException("A STRIPE payment method already exists."));

        expectProblem(admin(post("/api/payment-methods").content(VALID_STRIPE)), 409);
    }

    @Test
    void listGives200() throws Exception {
        given(service.list()).willReturn(List.of(stripe));

        admin(get("/api/payment-methods")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(METHOD_ID.toString()));
    }

    @Test
    void getGives200() throws Exception {
        given(service.get(METHOD_ID)).willReturn(stripe);

        admin(get("/api/payment-methods/" + METHOD_ID)).andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName").value("Stripe"));
    }

    @Test
    void unknownMethodGives404() throws Exception {
        given(service.get(METHOD_ID)).willThrow(new PaymentMethodNotFoundException(METHOD_ID));

        expectProblem(admin(get("/api/payment-methods/" + METHOD_ID)), 404);
    }

    @Test
    void invalidIdGives400() throws Exception {
        expectProblem(admin(get("/api/payment-methods/not-a-uuid")), 400);
    }

    @Test
    void updateGives200() throws Exception {
        given(service.update(eq(METHOD_ID), any())).willReturn(stripe);

        admin(put("/api/payment-methods/" + METHOD_ID).content("""
                {"displayName":"Stripe Morocco","enabled":false}
                """)).andExpect(status().isOk()).andExpect(jsonPath("$.provider").value("STRIPE"));

        verify(service).update(eq(METHOD_ID), any());
    }

    @Test
    void updateValidationGives400() throws Exception {
        expectProblem(admin(put("/api/payment-methods/" + METHOD_ID).content("""
                {"displayName":" ","enabled":true}
                """)), 400);
    }

    @Test
    void missingOrNullEnabledGives400() throws Exception {
        expectProblem(admin(post("/api/payment-methods").content("""
                {"provider":"PAYPAL","displayName":"PayPal"}
                """)), 400);
        expectProblem(admin(post("/api/payment-methods").content("""
                {"provider":"PAYPAL","displayName":"PayPal","enabled":null}
                """)), 400);
        expectProblem(admin(put("/api/payment-methods/" + METHOD_ID).content("""
                {"displayName":"PayPal"}
                """)), 400);
        expectProblem(admin(put("/api/payment-methods/" + METHOD_ID).content("""
                {"displayName":"PayPal","enabled":null}
                """)), 400);
        verifyNoInteractions(service);
    }

    @Test
    void deleteGives204() throws Exception {
        admin(delete("/api/payment-methods/" + METHOD_ID)).andExpect(status().isNoContent());
        verify(service).delete(METHOD_ID);
    }

    @Test
    void referencedMethodDeleteGives409() throws Exception {
        org.mockito.Mockito
                .doThrow(new PaymentMethodConflictException(
                        "This payment method is in use and cannot be deleted. Disable it instead."))
                .when(service).delete(METHOD_ID);

        expectProblem(admin(delete("/api/payment-methods/" + METHOD_ID)), 409);
    }

    // --- security (ADR-013): every route ADMIN only

    @Test
    void noTokenGives401() throws Exception {
        for (var request : allEndpoints()) {
            expectProblem(mvc.perform(request.contentType(MediaType.APPLICATION_JSON)), 401);
        }
        verifyNoInteractions(service);
    }

    @Test
    void otherRolesGive403() throws Exception {
        for (String role : new String[]{"TRAVELER", "TRAVEL_MANAGER"}) {
            String token = TestSecurity.token(role);
            for (var request : allEndpoints()) {
                expectProblem(mvc.perform(
                        request.header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)),
                        403);
            }
        }
        verifyNoInteractions(service);
    }

    private static List<org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder> allEndpoints() {
        return List.of(get("/api/payment-methods"), get("/api/payment-methods/" + METHOD_ID),
                post("/api/payment-methods").content(VALID_STRIPE), put("/api/payment-methods/" + METHOD_ID).content("""
                        {"displayName":"Stripe","enabled":true}
                        """), delete("/api/payment-methods/" + METHOD_ID));
    }

    private ResultActions admin(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request)
            throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer " + TestSecurity.token("ADMIN"))
                .contentType(MediaType.APPLICATION_JSON));
    }

    private static ResultActions expectProblem(ResultActions result, int status) throws Exception {
        return result.andExpect(status().is(status))
                .andExpect(header().string("Content-Type",
                        org.hamcrest.Matchers.containsString("application/problem+json")))
                .andExpect(jsonPath("$.status").value(status));
    }
}
