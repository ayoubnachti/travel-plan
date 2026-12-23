package com.travelplan.travel.security;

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
 * Access rules of the travel service (ADR-013). A resource server: it checks
 * the access token signed by the user service on every request, even when the
 * gateway already did, so a request that skips the gateway is still refused.
 * Reads are open to every role; managers can manage their own travels, while
 * administrative operations remain ADMIN-only (docs/contracts.md, section 9).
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
                        // First, because /api/travels/{id} matches it too.
                        .requestMatchers("/api/travels/ping").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/travels", "/api/travels/{id}", "/api/travels/upcoming")
                        .hasRole("TRAVELER")
                        .requestMatchers(HttpMethod.POST, "/api/travels/republish", "/api/travels/reassign")
                        .hasRole("ADMIN").requestMatchers(HttpMethod.POST, "/api/travels").hasRole("TRAVEL_MANAGER")
                        .requestMatchers(HttpMethod.PUT, "/api/travels/{id}").hasRole("TRAVEL_MANAGER")
                        .requestMatchers(HttpMethod.DELETE, "/api/travels/{id}").hasRole("TRAVEL_MANAGER").anyRequest()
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
