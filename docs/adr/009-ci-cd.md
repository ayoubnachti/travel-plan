# ADR-009: CI/CD

- **Status:** Accepted (agent setup still to decide, after measuring)
- **Date:** 2026-12-02
- **Deciders:** Ayoub (sign-off), Youssef

## Context

The brief asks for Jenkins to build, test and deploy, and SonarQube to check quality and security. The audit checks that:

- unit tests run on every PR;
- the SonarQube report has no errors or warnings that break CI;
- SonarQube logs show no deprecated or unsupported library warnings;
- vulnerabilities are fixed in PRs.

We reuse the Jenkins and SonarQube we already run on our server (ADR-010). The repo holds several services and a frontend.

## Decision

**One SonarQube project per module.** Six backend services plus the frontend: seven projects. Each one has its own quality gate.

**On every PR**, Jenkins:

1. checks the PR title and branch name (ADR-018);
2. finds which modules changed, and only builds those;
3. for each changed backend service (two at a time, JDK 25):
   - checks formatting (Spotless);
   - runs `mvn verify`: unit tests, integration tests with Testcontainers, coverage with JaCoCo;
   - runs the SonarQube PR analysis and waits for the quality gate;
   - fails if the scanner log has any `WARN` line;
4. for the frontend: lint (ESLint), unit tests (Vitest), SonarQube;
5. scans for secrets (gitleaks).

New code needs at least 80% test coverage.

**On `main`**, Jenkins:

1. runs the same checks on all modules;
2. builds the images and keeps them on the server (no registry);
3. tags each image with the git tree hash of its service folder (the commit SHA goes in a label);
4. runs the Ansible playbook to deploy (ADR-011);
5. waits for health checks, then runs a Playwright smoke test in Chromium and Firefox;
6. if all is good, tags the release `last-good`. If not, it rolls back to `last-good`.

**Every night**, Jenkins runs a full analysis of all modules.

**SonarQube stays on 26.5** with the community branch plugin. PR analysis needs this plugin, and no plugin release supports 26.11 yet. The image's Temurin 25.0.3 JVM truststore includes the compromised emSign ECC Root CA - G3 certificate. TP-9 removes that certificate in a derived image built from the pinned upstream image digest. AAA Certificate Services is already absent from the base image; the Dockerfile verifies both fingerprints are absent and retains the other emSign roots.

**Jenkins agents:** we decide on 4 December 2026, after measuring memory on the server.

## Not adopted

- **An extra CVE scanner (Trivy, OWASP Dependency-Check).** Dependabot and SonarQube already flag vulnerable dependencies. Another tool adds build time and more warnings to manage.
- **SonarQube 26.11 without the branch plugin.** No PR analysis, which the audit checks.
- **One SonarQube project for the whole repo.** One gate for everything. A problem in one service would block all the others.
- **An image registry.** Everything runs on one server, so local images are enough. We stopped Nexus to free memory.
- **Building every module on every PR.** Slower, and it uses more memory on a shared server.

## Consequences

- Only the services that changed are rebuilt and redeployed. The same code always gets the same image tag.
- A single `WARN` line in a scanner log fails the build. Deprecated libraries must be fixed, not ignored.
- A failed deploy rolls back by itself.
- Builds and SonarQube share memory with buy-01 on the same server. That is why we run at most two modules at a time.
