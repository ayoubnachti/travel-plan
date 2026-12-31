# Libraries

One line per direct dependency: what it does, where it is used, and why we chose it. Versions are
pinned and listed in ADR-006 (amended in TP-38). Sources: `backend/<service>/pom.xml` and
`frontend/package.json`, read on 2026-12-18 (tracing row updated on 2026-12-19, after #32). Libraries that only come in through another one
(for example Spring Cloud LoadBalancer or Popper) are not listed.

When the "Why" column says "standard starter", no alternative was compared: it is the usual Spring
Boot way to do that job.

## Explain it in the audit

1. **Why Spring Boot 4.2 and Spring Cloud 2026.0?** They were the latest GA releases when we
   started, and Boot 4 supports Java 25. Boot 4.1.3 and Spring Cloud 2025.1.5 were kept as a
   fallback, not needed (ADR-006).
2. **Why Spring Cloud Gateway and Eureka, not nginx or Kubernetes?** The gateway checks tokens,
   retries reads and picks a live replica from Eureka, so a new replica needs no config change.
   A separate load balancer would do part of that job only, and Kubernetes was dropped
   (ADR-003, ADR-004).
3. **Why no circuit breaker library?** Resilience4j was planned and not built. With the gateway's
   health check and a 1 s connect timeout, a service with no live replica already fails fast with
   a 503, only on its own routes (ADR-003 amendment).
4. **Why Flyway?** Every schema change is a reviewed, versioned SQL file. Hibernate only checks
   the schema; `ddl-auto=update` would change it with no history (ADR-007).
5. **Why Testcontainers?** The database tests run against a real `postgres:18.7`, the same image
   as in production, so constraints, cascades and locks are tested for real (ADR-006, ADR-007).
6. **Why Angular with ng-bootstrap, not Bootstrap's own JavaScript?** Bootstrap's JavaScript
   changes the page outside Angular's control. ng-bootstrap gives the same components written for
   Angular (ADR-019).
7. **Why Vitest, not Karma and Jasmine?** Vitest is Angular 22's default test runner. Angular has
   moved away from Karma (ADR-019).
8. **How do you keep libraries current and free of deprecated ones?** Every version is pinned.
   Dependabot opens update PRs every week. CI fails on any Maven `[WARNING]` that is not on a
   short allow list, and SonarQube analyses every PR ([ci-cd.md](ci-cd.md)).

## Backend: runtime

| Library | Used in | What it does | Why | Source |
|---|---|---|---|---|
| Spring Boot `4.2.0` (parent POM) | all | Framework, dependency versions (BOM) | Latest GA, Java 25 support | ADR-006 |
| Spring Cloud `2026.0.0` (BOM) | all | Versions of the Spring Cloud libraries | Built on Boot 4.2, includes Gateway CVE fixes | ADR-006 |
| `spring-cloud-starter-gateway-server-webflux` | gateway | Routing `/api/**`, retries, error answers | One entry point with routing, token check and retry; no separate load balancer needed | ADR-003, ADR-020 |
| `spring-boot-webclient` | gateway | `WebClient.Builder` for the load balancer's health checks | Not in the webflux starter since Boot 4; without it the health check is silently off | `backend/gateway/pom.xml` comment, TP-28 |
| `spring-cloud-starter-netflix-eureka-server` | discovery | Service registry, two peers | Replicas register themselves, no fixed list | ADR-003 |
| `spring-cloud-starter-netflix-eureka-client` | gateway, user, travel, booking, payment | Registers each replica, gets the list of the others | Same | ADR-003 |
| `spring-boot-starter-security-oauth2-resource-server` | all but discovery | Checks the JWT (RS256, key from `user`'s JWKS) and the role | Every service checks the token, not only the gateway; no identity server | ADR-013 |
| `spring-boot-starter-webmvc` | user, travel, booking, payment | REST controllers | Standard starter | |
| `spring-boot-starter-validation` | user, travel, booking, payment | Bean Validation on request bodies | Bad input gives 400, never 500 | ADR-020 |
| `spring-boot-starter-data-jpa` | user, travel, booking, payment | Hibernate, repositories | Standard starter; Hibernate only validates the schema | ADR-007 |
| `spring-boot-starter-flyway`, `flyway-database-postgresql` | user, travel, booking, payment | Versioned SQL migrations | Reviewed schema history; not `ddl-auto=update` | ADR-007 |
| `postgresql` (runtime) | user, travel, booking, payment | JDBC driver | Our database | ADR-007 |
| `spring-cloud-starter-vault-config` | user, travel, booking, payment | Reads the service's secrets from Vault at start, with its AppRole | No secret in the repo or the image | ADR-016 |
| `spring-boot-starter-rabbitmq` | user, travel, booking | Publishes and consumes the delete events | Outbox relay and idempotent consumer; not two-phase commit | ADR-005 |
| `spring-boot-starter-opentelemetry` | all | Micrometer Tracing with the OpenTelemetry SDK and OTLP exporter: spans to Tempo, the W3C `traceparent` (also saved with each outbox row), `trace.id` in the logs | Standard starter; replaced the tracing bridge without exporter in `user` and `travel` (TP-32) | [ADR-023](adr/023-observability.md), [observability.md](observability.md) |
| `spring-boot-starter-actuator` | all | `/actuator/health/readiness` | Docker health check and the gateway's replica health check | ADR-021, ADR-003 |
| Lombok (version from the Boot BOM) | user, booking | Generates getters and constructors at compile time | Less boilerplate; not in the jar | ADR-006 |

## Backend: tests and build

| Library or plugin | Used in | What it does | Why | Source |
|---|---|---|---|---|
| `spring-boot-starter-*-test`, `reactor-test`, security test starter | all | JUnit 5, Mockito, AssertJ, MockMvc, security test helpers | Standard starters | |
| Testcontainers (`testcontainers-junit-jupiter`, `testcontainers-postgresql`, `spring-boot-testcontainers`) | user, travel, booking, payment | Starts a real `postgres:18.7` for the database tests | Same image as production | ADR-006, ADR-009 |
| `spring-boot-maven-plugin` | all | Builds the executable, layered jar | The shared Dockerfile copies the layers | ADR-021 |
| `maven-compiler-plugin` | user, booking | Declares Lombok as an annotation processor | JDK 23+ no longer runs processors found on the classpath | ADR-006 |
| `maven-dependency-plugin` (`properties` goal) | all | Gives the path of the Mockito jar | Surefire loads Mockito as a Java agent instead of a warned self-attach | `backend/user/pom.xml` comment |
| `maven-surefire-plugin` | all | Runs the tests | Standard | |
| `jacoco-maven-plugin` `0.8.14` | all | Test coverage report | Sent to SonarQube | ADR-009 |
| `spotless-maven-plugin` `3.12.0`, Eclipse formatter `4.41` | all | Checks formatting in `mvn verify` (`backend/eclipse-formatter.xml`) | One style for both of us, checked by CI | ADR-018 |

## Frontend

| Library | Kind | What it does | Why | Source |
|---|---|---|---|---|
| Angular `22.3.2` (`common`, `compiler`, `core`, `forms`, `platform-browser`, `router`) | runtime | The admin dashboard framework | Supported until June 2028 (LTS) | ADR-019, ADR-006 |
| `@ng-bootstrap/ng-bootstrap` `21.0.0` | runtime | Modals, dropdowns, date pickers written for Angular | Not Bootstrap's own JavaScript, which works outside Angular | ADR-019 |
| `bootstrap` `5.3.8` | runtime | Layout, grid, styles | Responsive grid; the version ng-bootstrap 21 supports | ADR-019, ADR-006 |
| `rxjs` `7.8.2`, `tslib` `2.9.1` | runtime | Observables, TypeScript helpers | Required by Angular | |
| `@fontsource-variable/figtree` `5.3.1` | runtime (font files) | The Figtree variable font, bundled into the build from `styles.scss` | Self-hosted, so no request to another site; OFL-1.1 licence. Added in TP-129 | ADR-019 amendment, ADR-006 amendment |
| `@paypal/paypal-js` `12.0.0` | runtime, loaded on demand | Loads PayPal's browser SDK v6 (`web-sdk/v6/core`) and its types; imported as `@paypal/paypal-js/sdk-v6` with a dynamic `import()`, so it is not in the first bundle | PayPal's own loader; v6, because PayPal marks v5 as deprecated. Pulls in `promise-polyfill` `8.3.0` | ADR-022 amendment, [frontend/README.md](../frontend/README.md#payments) |
| `@angular/cli`, `@angular/build`, `@angular/compiler-cli` | dev | Build, dev server, compiler | Angular's own tools | |
| `typescript` `6.0.3` | dev | Compiler | Required by Angular | |
| `vitest` `5.1.2`, `@vitest/coverage-v8`, `jsdom` | dev | Unit tests, coverage (sent to SonarQube), a browser DOM for the tests | Angular 22's default runner; not Karma and Jasmine | ADR-019 |
| `eslint`, `@eslint/js`, `angular-eslint`, `typescript-eslint` | dev | Lint (`ng lint`) | Code style checked in CI | ADR-018 |
| `prettier` `3.10.2` | dev | Format check (`prettier --check`) | Same, in CI | [ci-cd.md](ci-cd.md) |
| `@types/node` | dev | Node types for the build config | Standard | |

## Tools outside the code

Pinned in the CI images or scripts, not in a POM or `package.json`.

| Tool | Pin | What it does | Source |
|---|---|---|---|
| SonarScanner for Maven | `5.9.0.7382` | Backend analysis | `Jenkinsfile` |
| `@sonar/scan` | `5.1.0` | Frontend analysis | `Jenkinsfile` |
| Gitleaks | `8.30.1` | Secret scan in CI | [ops/ci-server.md](ops/ci-server.md) |
| k6 | `grafana/k6:2.4.0` | Failover load test | `scripts/failover-test.sh`, [ops/failover.md](ops/failover.md) |
| ansible-core | `2.22.1` | Server setup and deploy, in a container | ADR-006, ADR-011 |

## Not adopted

| Library or tool | Why not | Source |
|---|---|---|
| Resilience4j (circuit breaker) | Health check plus a short connect timeout already fail fast | ADR-003 amendment |
| nginx or HAProxy between gateway and services | Eureka and the load balancer client already do it | ADR-003 |
| Keycloak | One more heavy service; our needs are simple | ADR-013 |
| HS256 JWT (shared secret) | Every service that can check a token could also create one | ADR-013 |
| springdoc-openapi | The OpenAPI page (#35) was cut | ADR-019 amendment |
| Karma and Jasmine | Angular moved away from Karma; Vitest is the default | ADR-019 |
| nginx for the frontend | One more image to pin; Caddy is already pinned | ADR-019 |
| Trivy, OWASP Dependency-Check | Dependabot and SonarQube already flag vulnerable dependencies | ADR-009 |
| Playwright | Cut (#34) | ADR-019 amendment |
| PayPal's Java SDK | Five simple REST calls; Spring's own `RestClient` does them without a new dependency | ADR-022 amendment |
| PayPal's browser SDK v5 (`sdk/js?client-id=…`) | PayPal marks it as deprecated; we use v6 | ADR-022 amendment |
