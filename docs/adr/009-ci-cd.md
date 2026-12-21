# ADR-009: CI/CD

- **Status:** Accepted (amended 2026-12-18 in TP-38: pipeline as built, agents decided, see the end)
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

## Amendment (TP-38, 2026-12-18): what was built

The pipeline is the `Jenkinsfile` at the repo root. It differs from the plan above:

| Plan | Built |
|---|---|
| Fail on any `WARN` line in the scanner log | Fails on any `[WARNING]` line in the `mvn verify` log that is not listed in `ci/allowed-warnings.txt`. The scanner log is not checked. |
| Frontend: lint, unit tests, SonarQube | `npm ci`, lint, format check, unit tests (Vitest), build, then SonarQube and its quality gate |
| New code needs 80% coverage | Set in SonarQube, not in the repo. Not verified. |
| Image tag = git tree hash of the service folder | Cut (#31). The images are built on the server and tagged with the commit (ADR-021 amendment, `docs/ops/deploy.md`). |
| Only changed services rebuilt and redeployed | Only on PRs are checks limited to changed modules. On `main`, every module is checked, and a deploy recreates every Spring container (`docs/ops/failover.md`, "Known limits"). |
| Playwright smoke test after deploy | Cut (#34). After a deploy, Ansible checks the public URL and the admin dashboard (`docs/ops/ansible.md`, `app` role). |
| `last-good` tag and automatic rollback | Not built. A failed deploy fails the build. To go back, deploy another commit by hand (`docs/ops/deploy.md`, "Deploy another commit by hand"). |
| Nightly full analysis | Not built. The job re-scans GitHub once a day (`periodicFolderTrigger` in `infra/ci/casc.yaml`), in case a webhook was missed. It only builds branches and PRs with new commits, so it is not a nightly analysis. |

**Agents (decided).** The controller has 0 executors. Two agents: `agent-backend` (JDK 25, Docker CLI, Gitleaks) and `agent-frontend` (Node). Details: `docs/ops/ci-server.md`, "What runs where" and "Versions".

**Still as planned:** PR title and branch check, Gitleaks, backend modules two at a time with `mvn verify` (Spotless, tests, JaCoCo), one SonarQube project per module with a PR analysis and its quality gate, SonarQube 26.5 with the branch plugin, and a deploy on `main` only after every other stage is green.

**Not adopted, now also true:** no registry, no extra CVE scanner.

## Amendment (TP-101, 2026-12-21): catalog

CI now covers seven backend services plus the frontend, so eight SonarQube projects (`travel-plan-catalog` is new).
A new module is added with the checklist in `docs/ops/ci-server.md`.
Nothing else in the pipeline changes.
