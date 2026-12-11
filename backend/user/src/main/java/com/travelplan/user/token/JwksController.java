package com.travelplan.user.token;

import com.nimbusds.jose.jwk.JWKSet;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public signing key as a JWK Set (RFC 7517). Outside {@code /api}: Caddy and
 * the gateway never route it; the other services read it inside the Docker
 * network (#15).
 */
@RestController
class JwksController {

    private final JWKSet publicJwkSet;

    JwksController(JWKSet publicJwkSet) {
        this.publicJwkSet = publicJwkSet;
    }

    @GetMapping("/.well-known/jwks.json")
    Map<String, Object> jwks() {
        return publicJwkSet.toJSONObject();
    }
}
