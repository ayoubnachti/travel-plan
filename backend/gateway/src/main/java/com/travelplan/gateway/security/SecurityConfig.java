package com.travelplan.gateway.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.oauth2.server.resource.web.server.authentication.ServerBearerTokenAuthenticationConverter;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.authentication.ServerAuthenticationConverter;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import reactor.core.publisher.Mono;

/**
 * First check at the edge (ADR-013): the gateway refuses a request without a
 * valid token before routing it. It does not look at the role: each service
 * checks the token again, then the role and the owner (TP-99). Open: the token
 * routes (sign-up, login, refresh, logout) and the container health check.
 * Anything outside /api/**, such as /internal/** or the gateway's own actuator,
 * is refused.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    @Bean
    SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http, ReactiveJwtDecoder jwtDecoder) {
        ProblemDetailSecurityHandlers problems = new ProblemDetailSecurityHandlers();
        http.securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                // No session and no cookie the gateway reads: each request carries its JWT.
                .csrf(csrf -> csrf.disable())
                .authorizeExchange(auth -> auth.pathMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .pathMatchers(HttpMethod.POST, "/api/auth/register", "/api/auth/login", "/api/auth/refresh",
                                "/api/auth/logout")
                        .permitAll().pathMatchers("/api/**").authenticated().anyExchange().denyAll())
                .oauth2ResourceServer(oauth -> oauth.bearerTokenConverter(bearerTokenConverter())
                        .jwt(jwt -> jwt.jwtDecoder(jwtDecoder)).authenticationEntryPoint(problems)
                        .accessDeniedHandler(problems))
                .exceptionHandling(errors -> errors.authenticationEntryPoint(problems).accessDeniedHandler(problems))
                .httpBasic(basic -> basic.disable()).formLogin(form -> form.disable())
                .logout(logout -> logout.disable());
        return http.build();
    }

    /**
     * Reads the Bearer header everywhere except the token routes (same rule as the
     * user service). A client calling /api/auth/refresh usually still sends its
     * expired access token; it must reach the user service instead of getting a 401
     * here.
     */
    static ServerAuthenticationConverter bearerTokenConverter() {
        ServerBearerTokenAuthenticationConverter header = new ServerBearerTokenAuthenticationConverter();
        return exchange -> {
            if (exchange.getRequest().getPath().pathWithinApplication().value().startsWith("/api/auth/")) {
                return Mono.<Authentication>empty();
            }
            return header.convert(exchange);
        };
    }
}
