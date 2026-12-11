package com.travelplan.booking.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Access rules of the booking service (ADR-013). A resource server: it checks
 * the access token signed by the user service on every request, even when the
 * gateway already did, so a request that skips the gateway is still refused.
 * Phase 1: every API needs the ADMIN role. Phase 2 opens routes per role here.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, JwtDecoder jwtDecoder) throws Exception {
        ProblemDetailSecurityHandlers problems = new ProblemDetailSecurityHandlers();
        http.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // No session and no cookie: each request carries its JWT in the Authorization
                // header.
                .csrf(csrf -> csrf.disable()).authorizeHttpRequests(auth -> auth
                        // Container health check. Actuator is not routed by Caddy or the gateway.
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll().anyRequest()
                        .hasRole("ADMIN"))
                .oauth2ResourceServer(
                        oauth -> oauth.jwt(jwt -> jwt.decoder(jwtDecoder).jwtAuthenticationConverter(roleConverter()))
                                .authenticationEntryPoint(problems).accessDeniedHandler(problems))
                .exceptionHandling(errors -> errors.authenticationEntryPoint(problems).accessDeniedHandler(problems))
                .httpBasic(basic -> basic.disable()).formLogin(form -> form.disable())
                .logout(logout -> logout.disable());
        return http.build();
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
