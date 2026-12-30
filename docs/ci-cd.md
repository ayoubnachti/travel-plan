# CI/CD

Jenkins builds and tests every pull request and every commit on `main`, runs a SonarQube analysis
with a quality gate, and deploys `main` to the server with Ansible. The pipeline is the
[`Jenkinsfile`](../Jenkinsfile) at the repo root. Decisions: ADR-009 (amended in TP-38), ADR-010
(CI home and access), ADR-018 (Git workflow). The Jenkins and SonarQube servers, their access
model and how to change them: [ops/ci-server.md](ops/ci-server.md).

## Explain it in the audit

1. **What runs on a pull request?** Checkout, secret scan (Gitleaks), PR title and branch check,
   then for each changed backend module `mvn verify` and a SonarQube analysis with its quality
   gate, and for the frontend lint, format check, unit tests, build and SonarQube. The table below
   has every stage.
2. **Are there unit tests, and do they run on every PR?** Yes. `mvn verify` runs the unit tests
   and the integration tests (Testcontainers with a real PostgreSQL) of every backend module the
   PR changed. Vitest runs the frontend tests when the PR touches `frontend/`. A change to the
   `Jenkinsfile` or `backend/Dockerfile` runs all modules. GitHub blocks the merge until this
   Jenkins check is green (ADR-018 amendment). Test counts per module are below.
3. **How can SonarQube break the build?** After each analysis, Jenkins waits up to 10 minutes for
   the quality gate. If the gate is not `OK`, the build fails, with a link to the SonarQube page in
   the log and on the build page. The gate's conditions (for example coverage on new code) are set
   in SonarQube, not in the repo: not verified here.
4. **Can a warning break the build?** A Maven `[WARNING]` line in the `mvn verify` log fails the
   build, unless the exact line is in `ci/allowed-warnings.txt`. Today that file holds two lines,
   both about Flyway's extra repositories ([ops/known-warnings.md](ops/known-warnings.md)). The
   SonarQube scanner's own log is not checked by the pipeline. So "no warning about unsupported or
   deprecated libraries in the scanner log" is checked by reading the log, not by the build.
5. **How are vulnerabilities handled?** Dependabot opens update PRs every week for Maven, npm,
   Docker images, Compose files and the Ansible image's pip packages ([security.md](security.md)).
   They go through the same pipeline. SonarQube reports vulnerabilities in each PR analysis, and
   the gate fails the build if its conditions are not met (conditions not verified, see 3).
   Gitleaks fails the build on a committed secret.
6. **How are naming and style checked?** The `Validate PR` stage fails the build if the branch is
   not `<type>/TP-<n>-<words>` or the title is not `<type>(<scope>): TP-<n> <text>`. Allowed types:
   `feat`, `fix`, `docs`, `chore`, `test`, `build`, `ci`, `refactor`, `perf`. Dependabot PRs skip
   this check. Code style: Spotless in `mvn verify` (Java), ESLint and Prettier (frontend).
7. **How does a deploy happen?** The automatic deploy is paused since 2026-12-20, until the phase 1
   audits end ([ops/deploy.md](ops/deploy.md#deploy-pause-tp-99)). When it is on: only on `main`,
   and only after every other stage is green. The
   `Deploy` stage runs `scripts/ci-deploy.sh`, which runs `deploy.yml` over SSH with the deploy
   key. Ansible builds the images on the server, starts them, and checks the public URL and the
   dashboard ([ops/deploy.md](ops/deploy.md)). There is no automatic rollback.
   Jenkins holds no Vault token, so it never creates a secret: when a login or password file is
   missing on the server, the stage stops before changing anything, and a root-token run from the
   laptop must create it. Real example, 2026-12-19: the first deploy after #95 (Tempo and Grafana)
   stopped at `Missing on the server: ['grafana_admin_password']`. The root-token run
   `site.yml --tags vault,app` created it, and its second run gave `ok=51 changed=0 failed=0`.
8. **Who can change the pipeline?** Only through a reviewed PR. The `Jenkinsfile` takes effect
   when it is merged. The Jenkins configuration (`infra/ci/casc.yaml`) takes effect when Ayoub
   runs the `ci` role. Nobody changes settings in the Jenkins UI. Youssef can run builds and read
   logs; Ayoub is the Jenkins admin (ADR-010).

## Stages

From the [`Jenkinsfile`](../Jenkinsfile). Options: one build at a time per branch, 45 minutes
timeout, timestamps.

| Stage | Runs on | When | What | Fails when |
|---|---|---|---|---|
| Checkout | `agent-backend` | always | `checkout scm`; a PR is built merged with its target branch | |
| Secret Scan | `agent-backend` | always | `gitleaks git --redact` on the PR's new commits, or `HEAD` on `main` | a secret is found |
| Validate PR | `agent-backend` | PRs | branch name and PR title against the patterns in answer 6 | a name does not match |
| Detect Changed Modules | `agent-backend` | always | PR: the backend modules with changed files, and whether `frontend/` changed. `main`: everything | |
| Backend Build and Test | `agent-backend`, JDK 25 | a backend module changed | `./mvnw clean verify` per module, two modules at a time | a test fails, Spotless fails, or an unlisted `[WARNING]` line |
| SonarQube Analysis and Quality Gate | `agent-backend` | a backend module changed | one analysis per module (`travel-plan-<module>`), PR analysis on PRs, JaCoCo coverage; then the gate | the gate is not `OK` |
| Frontend CI | `agent-frontend`, Node | `frontend/` changed | `npm ci`, `ng lint`, `prettier --check`, Vitest with coverage, `ng build`, then SonarQube (`travel-plan-web`) and its gate | any step fails, or the gate is not `OK` |
| Deploy (paused, TP-99) | `agent-backend` | `main` only, and `AUTO_DEPLOY` is `'true'` | `scripts/ci-deploy.sh` → `deploy.yml` (`-e app_provision=false`) | Ansible fails, a login or password file is missing on the server, or the public URL or the dashboard does not answer |

After every build: JUnit results are published, and the JaCoCo reports are kept as build
artifacts.

## Tests

Measured on 2026-12-30 by counting files that contain `@Test` (backend) or end in `.spec.ts`
(frontend). A file count, not a test count.

| Module | Test files | Database tests |
|---|---|---|
| `gateway` | 9 | none |
| `discovery` | 2 | none |
| `user` | 18 | Testcontainers, PostgreSQL |
| `travel` | 14 | Testcontainers, PostgreSQL |
| `booking` | 27 | Testcontainers, PostgreSQL |
| `payment` | 16 | Testcontainers, PostgreSQL; a fake PayPal over HTTP on localhost for the timeouts |
| `catalog` | 9 | none |
| `frontend` | 35 | none (Vitest); PayPal's SDK replaced by a fake, no test loads PayPal's script |

What the payment tests cover: [payment-api.md](payment-api.md), "Tests". Manual proofs of the
other APIs: the "Proof" sections of [auth.md](auth.md), [users-api.md](users-api.md) and
[booking-api.md](booking-api.md).

## SonarQube

- Eight projects, one per module: `travel-plan-gateway`, `-discovery`, `-user`, `-travel`,
  `-booking`, `-payment`, `-catalog`, `-web`. All private.
- SonarQube 26.5 Community with the community branch plugin, so PRs get their own analysis
  (ADR-009, ADR-006).
- Jenkins learns the gate result through a webhook signed with a secret
  ([ops/ci-server.md](ops/ci-server.md), "SonarQube quality-gate webhook").
- The quality gate and its conditions are set in SonarQube, not in the repo.

## Not built

Planned in ADR-009 and not built, with the reason in the ADR-009 amendment: image tags from the
git tree hash (#31), a Playwright smoke test after deploy (#34), a `last-good` tag with automatic
rollback, and a nightly full analysis.

## Known limits

- **The SonarQube scanner log is not checked by the build.** Only Maven's `[WARNING]` lines are.
- **The quality gate's conditions are not in the repo.** A change in SonarQube is not reviewed in
  a PR.
- **On `main`, every module is built and analysed**, and the deploy recreates every Spring
  container: about 40 s of errors ([ops/failover.md](ops/failover.md), "Known limits").
- **No rollback.** A failed deploy fails the build. To go back, deploy another commit by hand
  ([ops/deploy.md](ops/deploy.md), "Deploy another commit by hand").
- **A PR's `Jenkinsfile` runs with the deploy key in reach.** Builds of branches from this repo use
  the PR's own `Jenkinsfile`, so only people with write access are trusted
  ([ops/deploy.md](ops/deploy.md), "Known limits").
- **No CI badge from Jenkins:** anonymous users get nothing from this Jenkins (403), and the
  badge plugin is not installed ([ops/ci-server.md](ops/ci-server.md), "Access model").
