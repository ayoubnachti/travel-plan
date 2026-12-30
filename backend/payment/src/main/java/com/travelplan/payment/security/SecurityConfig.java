package com.travelplan.payment.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Access rules of the payment service (ADR-013). A resource server: it checks
 * the access token signed by the user service on every request, even when the
 * gateway already did, so a request that skips the gateway is still refused.
 * Every API needs the ADMIN role, except paying:
 * {@code GET /api/payments/config} and {@code POST /api/payments} are open to
 * any role (TP-105, docs/contracts.md section 9), and so are the internal
 * {@code POST /internal/payments/{id}/capture} and {@code /refund}, called by
 * booking with the user's token.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, JwtDecoder jwtDecoder) {
        ProblemDetailSecurityHandlers problems = new ProblemDetailSecurityHandlers();
        http.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // No session and no cookie: each request carries its JWT in the Authorization
                // header.
                .csrf(csrf -> csrf.disable()).authorizeHttpRequests(auth -> auth
                        // Container health check. Actuator is not routed by Caddy or the gateway.
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        // Paying (L7, docs/contracts.md section 9): any role, by method and path.
                        .requestMatchers(HttpMethod.GET, "/api/payments/config").hasRole("TRAVELER")
                        .requestMatchers(HttpMethod.POST, "/api/payments").hasRole("TRAVELER")
                        // Capture and refund (L7): booking forwards the traveler's token, or the
                        // manager's or admin's for a cancel. The gateway never routes /internal/**.
                        .requestMatchers(HttpMethod.POST, "/internal/payments/*/capture", "/internal/payments/*/refund")
                        .hasRole("TRAVELER").anyRequest().hasRole("ADMIN"))
                .oauth2ResourceServer(
                        oauth -> oauth.jwt(jwt -> jwt.decoder(jwtDecoder).jwtAuthenticationConverter(roleConverter()))
                                .authenticationEntryPoint(problems).accessDeniedHandler(problems))
                .exceptionHandling(errors -> errors.authenticationEntryPoint(problems).accessDeniedHandler(problems))
                .httpBasic(basic -> basic.disable()).formLogin(form -> form.disable())
                .logout(logout -> logout.disable());
        return http.build();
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

    /**
     * Claim {@code role: ADMIN} becomes authority {@code ROLE_ADMIN} (same as the
     * user service).
     */
    static JwtAuthenticationConverter roleConverter() {
        JwtGrantedAuthoritiesConverter authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthoritiesClaimName("role");
        authorities.setAuthorityPrefix("ROLE_");
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        return converter;
    }
}
