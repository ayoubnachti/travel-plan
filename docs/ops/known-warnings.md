# Known warnings

Log lines that appear today, why they appear, and why we leave them. Re-check on every
Spring Boot / Spring Cloud upgrade.

## Explain it in the audit

1. **What this page is:** every warning that shows today in logs or builds, its cause, and why it
   stays. It is checked again on every Spring Boot or Spring Cloud upgrade.
2. **Each row has a reason and an end.** The cause is upstream or harmless, and the row says when to
   remove it (an upstream fix, a version, a ticket).
3. **CI fails on any new Maven warning.** Only full lines listed in `ci/allowed-warnings.txt` pass.
   An empty line in that file would match everything, so it must not have one.
4. **Silencing is narrow.** The Ansible filter hides one message only. The Lombok flag applies to the
   `user` module's build, not to the running service.
5. **Upstream bugs are tracked.** Example: the Eureka dashboard bug is fixed in 5.1.1, and Dependabot
   will pick it up.
6. **Dev-only warnings stay in dev.** Vault's dev-mode warning never shows on the server, which runs
   Vault in server mode.

## Warnings

| Where | Message | Cause | Decision |
|---|---|---|---|
| discovery (dashboard) | Navbar and styling missing; browser console `Unexpected token '?'` in `wro.js` | `wro.js` ships as a 2-byte placeholder in spring-cloud-netflix-eureka-server 5.1.0 | Upstream bug [spring-cloud-netflix#4637](https://github.com/spring-cloud/spring-cloud-netflix/issues/4637), fixed for 5.1.1 / Spring Cloud 2026.0.1. Dashboard is internal-only. Picked up by Dependabot. |
| discovery | `sun.misc.Unsafe::objectFieldOffset ... SunUnsafeReflectionProvider` | xstream, a Eureka dependency, on JDK 25 | Upstream; no action on our side. |
| discovery | `Failed to set up a Bean Validation provider` (INFO) | `jakarta.validation-api` arrives transitively without an implementation | Discovery validates nothing; Spring skips validation. |
| gateway | `HV000271: Using @Valid on a container ... routes / predicates / filters` | Spring Cloud Gateway's own `GatewayProperties` | Upstream; no action on our side. |
| discovery | `The replica size seems to be empty` | Single-node Eureka in the skeleton | Gone since TP-28 (two peers). Still printed by a discovery started alone (tests). |
| vault (dev) | `WARNING! dev mode is enabled! In this mode, Vault runs entirely in-memory...` at start | The local Vault runs in dev mode (`compose.dev.yaml`) | Expected in dev. Never appears on the server, which runs Vault in server mode (ADR-016). |
| `docker compose ps` / `images` | IMAGE shows `sha256:...` or `<none>`, `0B`, platform `unknown` for our built services | With Docker Desktop's containerd image store, the container records the platform manifest digest while the tag points to the image index, so Compose can't match them for display | Harmless: the containers run the tagged `travelplan/<service>:dev` images. |
| Ansible container (`scripts/ansible.sh`) | `CryptographyDeprecationWarning: DSA is deprecated and support will be removed in a future release` | cryptography 51.0.0 deprecated DSA; ansible-core 2.22.1 still imports the DSA types | Hidden by `PYTHONWARNINGS="ignore:DSA is deprecated"` in `infra/ansible/image/Dockerfile` (this message only; other warnings still show). We stay on cryptography 51 instead of pinning 50.0.2. Remove the filter when an ansible-core release stops importing DSA. |
| Ansible run (vault role, "Check which secrets exist") | `[DEPRECATION WARNING]: Inferring a task failure from a non-zero rc is deprecated ... removed from ansible-core version 2.24` | `vault kv metadata get` answers rc 2 for a secret that doesn't exist yet; ansible-core 2.22 warns about non-zero `rc` from `docker_container_exec` even though the task has its own `failed_when` | Harmless today (the task's `failed_when` decides). Shows only when a secret is missing. Check again before moving to ansible-core 2.24. |
| every Spring service | `InstanceInfoReplicator: Ignoring onDemand update due to rate limiter` (WARN, at start) | `eureka.client.healthcheck.enabled: true`: the status changes several times during start-up and the Eureka client rate-limits the extra updates | Harmless: the next regular update sends the final status. Seen since TP-5; noted in TP-13. |
| gateway | `WARNING: A restricted method in java.lang.System has been called ... io.netty.util.internal.NativeLibraryUtil` | Netty loads its native transport; Java 25 warns about native access | Harmless today. Silenced later with `--enable-native-access=ALL-UNNAMED` in the shared Dockerfile (gateway work, TP-28). |
| Maven (CI, `user`) | `[WARNING] Could not transfer metadata /.meta/prefixes.txt from/to flyway-community-db-support (...) HTTP Status: 401` and the same for `MavenFeed` (red-gate.pkgs.visualstudio.com) | Flyway 12.11.0's parent POM declares extra repositories (GitHub Packages, Red Gate's private feed). Maven 3.10 asks every known repository for its optional `prefixes.txt`; these two need a login, so they answer 401. Nothing is downloaded from them | Allowed in `ci/allowed-warnings.txt` with the full line (any other repository or warning still fails the build). That file must hold patterns only: **an empty line would match everything and switch the check off**. Remove when Flyway drops those repositories. Added in TP-13. |
| Maven (`user` compile) | `WARNING: sun.misc.Unsafe::objectFieldOffset has been called by lombok.permit.Permit` (4 lines) | Lombok's annotation processor runs in the Maven JVM and uses `sun.misc.Unsafe`; JDK 24+ warns by default (JEP 498) | Silenced for this module's build only: `backend/user/.mvn/jvm.config` sets `--sun-misc-unsafe-memory-access=allow` (javac runs inside the Maven JVM). The running service is not affected. Remove when Lombok stops using `Unsafe`. Added in TP-13. |
