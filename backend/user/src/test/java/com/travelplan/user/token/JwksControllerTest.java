package com.travelplan.user.token;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.JWKSet;
import com.travelplan.user.security.TestSecurity;
import java.security.interfaces.RSAPublicKey;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

// The JWKS must be readable without a token (the other services fetch it, #15), and only the public key.
@WebMvcTest(controllers = JwksController.class, properties = {"spring.cloud.vault.enabled=false",
        "spring.config.on-not-found=ignore"})
@Import({TestSecurity.class, JwksControllerTest.Keys.class})
class JwksControllerTest {

    @TestConfiguration
    static class Keys {
        @Bean
        JWKSet publicJwkSet(RSAPublicKey jwtPublicKey) throws JOSEException {
            return new JwtConfig().publicJwkSet(jwtPublicKey);
        }
    }

    @Autowired
    private MockMvc mvc;

    @Test
    void jwksIsOpenAndHoldsThePublicKeyOnly() throws Exception {
        mvc.perform(get("/.well-known/jwks.json")).andExpect(status().isOk()).andExpect(jsonPath("$.keys", hasSize(1)))
                .andExpect(jsonPath("$.keys[0].kty").value("RSA")).andExpect(jsonPath("$.keys[0].kid").exists())
                .andExpect(jsonPath("$.keys[0].d").doesNotExist());
    }
}
