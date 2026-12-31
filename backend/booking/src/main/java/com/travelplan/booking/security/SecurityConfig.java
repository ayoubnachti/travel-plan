package com.travelplan.booking.security;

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
 * Access rules of the booking service (ADR-013). A resource server: it checks
 * the access token signed by the user service on every request, even when the
 * gateway already did, so a request that skips the gateway is still refused.
 * Routes open to other roles as docs/contracts.md section 9 says, each with its
 * ticket; everything else needs ADMIN. The minimum role is checked here, the
 * ownership in the service.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    /** The lowest role: with the hierarchy, every signed-in user has it. */
    private static final String TRAVELER = "TRAVELER";
    private static final String TRAVEL_MANAGER = "TRAVEL_MANAGER";
    private static final String ADMIN = "ADMIN";

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, JwtDecoder jwtDecoder) {
        ProblemDetailSecurityHandlers problems = new ProblemDetailSecurityHandlers();
        http.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // No session and no cookie: each request carries its JWT in the Authorization
                // header.
                .csrf(csrf -> csrf.disable()).authorizeHttpRequests(auth -> auth
                        // Container health check. Actuator is not routed by Caddy or the gateway.
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        // Before /api/bookings/{id}, which matches it too.
                        .requestMatchers("/api/bookings/ping").hasRole(ADMIN)
                        .requestMatchers(HttpMethod.POST, "/api/bookings/republish").hasRole(ADMIN)
                        // Subscribe and cancel (TP-103): any role. Ownership is checked in
                        // BookingService.
                        .requestMatchers(HttpMethod.POST, "/api/bookings").hasRole(TRAVELER)
                        .requestMatchers(HttpMethod.DELETE, "/api/bookings/{id}").hasRole(TRAVELER)
                        // My trips, places left, one booking (TP-103): any role, ownership in
                        // BookingService. /me and /places match {id} too: same rule.
                        .requestMatchers(HttpMethod.GET, "/api/bookings/me", "/api/bookings/places",
                                "/api/bookings/{id}")
                        .hasRole(TRAVELER)
                        // The subscriber list: managers (their own travels) and ADMIN.
                        .requestMatchers(HttpMethod.GET, "/api/bookings").hasRole(TRAVEL_MANAGER)
                        .requestMatchers(HttpMethod.POST, "/api/feedback", "/api/reports").hasRole(TRAVELER)
                        // Dashboards (TP-108). Before /api/stats/managers/{id}, which matches
                        // /me too and is open to every role.
                        .requestMatchers(HttpMethod.GET, "/api/stats/managers/me").hasRole(TRAVEL_MANAGER)
                        .requestMatchers(HttpMethod.GET, "/api/stats/admin").hasRole(ADMIN)
                        .requestMatchers(HttpMethod.GET, "/api/feedback", "/api/stats/managers/{id}").hasRole(TRAVELER)
                        .requestMatchers(HttpMethod.GET, "/api/stats/travelers/{id}").hasRole(TRAVELER)
                        .requestMatchers(HttpMethod.GET, "/api/reports").hasRole(ADMIN)
                        // travel asks before a delete, with the token of the person deleting. Never
                        // routed by the gateway (docs/contracts.md section 1).
                        .requestMatchers(HttpMethod.GET, "/internal/bookings/active").hasRole(TRAVEL_MANAGER)
                        // Everything else, the ping routes included.
                        .anyRequest().hasRole(ADMIN))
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
