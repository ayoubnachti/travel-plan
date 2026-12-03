# Known warnings

Log lines that appear today, why they appear, and why we leave them. Re-check on every
Spring Boot / Spring Cloud upgrade.

| Where | Message | Cause | Decision |
|---|---|---|---|
| discovery (dashboard) | Navbar and styling missing; browser console `Unexpected token '?'` in `wro.js` | `wro.js` ships as a 2-byte placeholder in spring-cloud-netflix-eureka-server 5.1.0 | Upstream bug [spring-cloud-netflix#4637](https://github.com/spring-cloud/spring-cloud-netflix/issues/4637), fixed for 5.1.1 / Spring Cloud 2026.0.1. Dashboard is internal-only. Picked up by Dependabot. |
| discovery | `sun.misc.Unsafe::objectFieldOffset ... SunUnsafeReflectionProvider` | xstream, a Eureka dependency, on JDK 25 | Upstream; no action on our side. |
| discovery | `Failed to set up a Bean Validation provider` (INFO) | `jakarta.validation-api` arrives transitively without an implementation | Discovery validates nothing; Spring skips validation. |
| gateway | `HV000271: Using @Valid on a container ... routes / predicates / filters` | Spring Cloud Gateway's own `GatewayProperties` | Upstream; no action on our side. |
| discovery | `The replica size seems to be empty` | Single-node Eureka in the skeleton | Disappears in peer mode (load-balancing/failover ticket). |