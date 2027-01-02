package com.travelplan.user.security;

import com.travelplan.user.token.JwtProperties;
import java.security.interfaces.RSAPublicKey;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Access rules of the user service (ADR-013). Open: the routes a client needs
 * to get a token, sign-up included. "Who am I", the names lookup and deleting
 * your own account: the three roles (TP-99, TP-110). Everything else: ADMIN. No
 * session: each request carries its JWT.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, JwtDecoder jwtDecoder) {
        ProblemDetailSecurityHandlers problems = new ProblemDetailSecurityHandlers();
        http.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // No session cookie to ride on; the refresh cookie is SameSite=Strict and path
                // /api/auth.
                .csrf(csrf -> csrf.disable())
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, "/api/auth/register", "/api/auth/login", "/api/auth/refresh",
                                "/api/auth/logout")
                        .permitAll().requestMatchers(HttpMethod.GET, "/.well-known/jwks.json").permitAll()
                        // Container health check. Actuator is not routed by Caddy or the gateway.
                        .requestMatchers("/actuator/health/**", "/actuator/health").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/users/me", "/api/users/names").hasRole("TRAVELER")
                        // Delete my own account (TP-110): the id comes from the token.
                        .requestMatchers(HttpMethod.DELETE, "/api/users/me").hasRole("TRAVELER")
                        // Everything else needs ADMIN, ping included.
                        .anyRequest().hasRole("ADMIN"))
                .oauth2ResourceServer(oauth -> oauth.bearerTokenResolver(bearerTokenResolver())
                        .jwt(jwt -> jwt.decoder(jwtDecoder).jwtAuthenticationConverter(roleConverter()))
                        .authenticationEntryPoint(problems).accessDeniedHandler(problems))
                .exceptionHandling(errors -> errors.authenticationEntryPoint(problems).accessDeniedHandler(problems))
                .httpBasic(basic -> basic.disable()).formLogin(form -> form.disable())
                .logout(logout -> logout.disable());
        return http.build();
    }

    /**
     * Checks signature (our public key), expiry and issuer. No network call: user
     * owns the key.
     */
    @Bean
    JwtDecoder jwtDecoder(RSAPublicKey jwtPublicKey, JwtProperties properties) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(jwtPublicKey).build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(properties.issuer()));
        return decoder;
    }

    /**
     * Reads the Bearer header everywhere except the open token routes. A client
     * calling /api/auth/refresh usually still sends its expired access token; it
     * must reach the refresh endpoint instead of getting a 401 for that token.
     */
    static BearerTokenResolver bearerTokenResolver() {
        DefaultBearerTokenResolver header = new DefaultBearerTokenResolver();
        return request -> {
            String path = request.getRequestURI().substring(request.getContextPath().length());
            if (path.startsWith("/api/auth/") || path.startsWith("/.well-known/")) {
                return null;
            }
            return header.resolve(request);
        };
    }

    /**
     * ADMIN includes TRAVEL_MANAGER, which includes TRAVELER (docs/contracts.md):
     * {@code hasRole("TRAVELER")} also lets the other two in. Spring Security reads
     * this bean for the rules above. Same bean in every service.
     */
    @Bean
    static RoleHierarchy roleHierarchy() {
        return RoleHierarchyImpl.fromHierarchy("ROLE_ADMIN > ROLE_TRAVEL_MANAGER\nROLE_TRAVEL_MANAGER > ROLE_TRAVELER");
    }

    /** Claim {@code role: ADMIN} becomes authority {@code ROLE_ADMIN}. */
    static JwtAuthenticationConverter roleConverter() {
        JwtGrantedAuthoritiesConverter authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthoritiesClaimName("role");
        authorities.setAuthorityPrefix("ROLE_");
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        return converter;
    }
}
