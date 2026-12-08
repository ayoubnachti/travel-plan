# CI server (Jenkins + SonarQube)

This page explains the CI server that builds Travel-Plan: what runs where, who can do what, and how to change, verify, back up and restore it.
It was set up in TP-8 (2026-12-04). TP-54 (2026-12-07) added Gitleaks and the SonarQube quality-gate webhook.

The server is shared with buy-01. Changes must not break buy-01's jobs.

## What runs where

| Item | Value |
|---|---|
| Host | OCI instance, arm64, 4 vCPU, 23 GiB RAM, reached over Tailscale (`ubuntu@oci-demo`) |
| Config folder | `/home/ubuntu/mr-jenk/jenkins` (git checkout of `ayoubnachti/nexus`, branch `chore/TP-8-jenkins`) |
| Compose project | `jenkins` |
| Compose files | `docker-compose.yml` + `docker-compose.server.yml` (always pass both) |
| Services | `jenkins` (controller), `agent-backend`, `agent-frontend`, `sonarqube`, `sonar-db`, `mongo-test` (stays stopped) |
| Jenkins URL | `https://jenkins.ayoubnachti.dev` (through Caddy, no host port) |
| Secrets | `jenkins/.env` on the server (git-ignored). `.env.example` lists the keys |

Use this helper in every command below:

```bash
cd /home/ubuntu/mr-jenk/jenkins
DC="docker compose -f docker-compose.yml -f docker-compose.server.yml"
```

The server Compose and Jenkins configuration remain in the `nexus` repository until TP-29, when the config will move into this repo (Ansible `ci` role).

## Versions

| Component | Version | Why this one |
|---|---|---|
| Jenkins controller | `jenkins/jenkins:2.580.3-lts-jdk21` | Latest LTS (2026-11-25). 2.580.2 had security fixes, 2.580.1 was affected |
| Configuration as Code | `2153.v419360f1db_66` | Fix for SECURITY-4429 is 2148 or later |
| Script Security | `1436.1438.v3dc5ef7d16f2` | Fix for SECURITY-4278 |
| Pipeline: Groovy (`workflow-cps`) | `4403.4405.va_b_cdb_b_d0b_89f` | Fix for SECURITY-4152 |
| Git client | `6.7.1` | Fix for CVE-2026-57282 is 6.6.1 or later |
| Pipeline: Multibranch | `842.v3a_b_59b_57b_e6e` | Fix for SECURITY-3729 |
| Matrix Authorization Strategy | `3.3` | Not in `jenkins.war` since 2.574, must be listed |
| Backend agent | `jenkins/ssh-agent:9.9.0-jdk21` + JDK 25 from `eclipse-temurin:25.0.5.1_2-jdk-noble` + Docker CLI `docker:29.9.2-cli` | All tags pinned. JDK 21 stays the default for buy-01 |
| Gitleaks (on `agent-backend`) | `8.30.1` in `/usr/local/bin` | Latest release. Downloaded with `ADD --checksum` against the official checksums file, owned by root |
| SonarScanner for Maven (used in the Jenkinsfile) | `5.9.0.7382` | Latest release; always call it with the full version, never `sonar:sonar` |
| SonarQube | `26.5.0.122743` (community branch plugin image) | Kept on 26.5, see TP-9 |

`plugins.txt` pins the direct plugins and the security-critical dependencies. Other dependencies resolve at build time.

## SonarQube truststore (TP-9)

SonarQube uses the `mc1arke/sonarqube-with-community-branch-plugin` image.
Keep version `26.5.0.122743-community`: the Community Branch Plugin is required
for pull-request analysis.

The upstream image contains the compromised **emSign ECC Root CA - G3**
certificate in the JVM `cacerts` truststore. TP-9 builds a derived image from
the exact upstream image digest and removes only that certificate. The
**AAA Certificate Services** fingerprint is also checked, but that certificate
is already absent from the upstream image. Other emSign roots must remain.

Dockerfile: `infra/ci/sonarqube/Dockerfile`.

Build from the Travel-Plan repository root:

```bash
docker build -t travel-plan-sonarqube:local infra/ci/sonarqube
```

The Dockerfile verifies during the build that:

- exactly one certificate was removed;
- the emSign ECC Root CA - G3 fingerprint is absent;
- the AAA Certificate Services fingerprint is absent;
- the emSign ECC Root CA - G1 fingerprint remains present.

Inspect the resulting JVM truststore:

```bash
docker run --rm --entrypoint sh travel-plan-sonarqube:local -c \
  'keytool -list -v -cacerts -storepass changeit'
```

Compare the output with the fingerprints recorded in the Dockerfile. Do not
remove other emSign roots or modify the OS trust bundle under `/etc/ssl/certs`.

For a runtime smoke test, start the derived image with a test PostgreSQL
database and check:

```bash
curl -sS http://localhost:9000/api/system/status
```

The expected status is `UP`. Also check the SonarQube logs for
`SonarQube is operational` and `Loaded core extensions: Community Branch Plugin`.
The web and compute-engine `-javaagent` options for the Community Branch Plugin
must remain configured; do not override `SONAR_WEB_JAVAADDITIONALOPTS` or
`SONAR_CE_JAVAADDITIONALOPTS` to set a custom truststore.

**Rebuild when the base image tag or digest changes.** Re-check the upstream
truststore, update the pinned reference and certificate checks as needed, then
repeat the build, certificate checks and runtime smoke test before rollout.
Production backup, image swap, rollback and server verification are owned by
the server administrator; do not perform them as part of a local build.

## Access model

### Jenkins

Configured as code in `casc.yaml` (Configuration as Code, matrix-auth 3.3 syntax).

| Who | Global | `travel-plan` job | buy-01 jobs |
|---|---|---|---|
| Admin (`JENKINS_ADMIN_ID`) | Overall/Administer | all | all |
| `Jaouhar-Yossef` | Overall/Read | Job Read, Build, Cancel, Workspace | not visible (404) |
| anonymous | nothing (403) | nothing | nothing |

Youssef has no Configure, no Credentials, no Script Console and no Replay.
Passwords come from `.env`. Configuration as Code sets them again on every restart, so a password changed in the UI is reset.

### SonarQube

| Who | `travel-plan-*` (7 private projects) | buy-01 projects | Global |
|---|---|---|---|
| `jenkins-ci` (CI token) | Browse, Execute Analysis | read only | nothing |
| `travel-plan-devs` (Youssef) | Browse, See Source Code | read only | nothing |
| `sonar-users` (every account) | nothing | read only | nothing |
| `sonar-administrators` | all | all | all, including Execute Analysis |

- Permission template `travel-plan` (key pattern `travel-plan-.*`) gives these rights.
- Projects are created by an admin, not by the first analysis. CI cannot create projects.
- Project keys: `travel-plan-gateway`, `-discovery`, `-user`, `-travel`, `-booking`, `-payment`, `-web`.
- The `jenkins-ci` token expires on **2027-12-04**.

### GitHub

- GitHub App `travel-plan-jenkins-ayoubnachti` (App ID 6060457), installed on `ayoubnachti/travel-plan` only.
- Permissions: Commit statuses read and write, Contents read, Metadata read, Pull requests read.
- Events: Push, Pull request. Webhook `https://jenkins.ayoubnachti.dev/github-webhook/`, signed with a secret (SHA-256).

### SonarQube quality-gate webhook (TP-54)

- Each of the 7 `travel-plan-*` projects has a webhook `jenkins` → `http://jenkins:8080/sonarqube-webhook/` (internal Docker URL) with a secret. buy-01 projects have none.
- Jenkins checks the signature: the `sonarqube` installation has `webhookSecretId: sonar-webhook-secret`. A Jenkinsfile only calls `waitForQualityGate`, without a secret ID.
- The credential `sonar-webhook-secret` must be **GLOBAL**: `waitForQualityGate` looks it up in the job's context, so a SYSTEM credential gives "credential could not be found" and the pipeline aborts.
- `/sonarqube-webhook/` is reachable from the internet through Caddy. The secret stops outsiders from posting a fake gate result.
- SonarQube rejects webhook URLs that point to loopback addresses (`sonar.validateWebhooks`, on). The Docker address of `jenkins` is accepted by this 26.5 Community build. Newer SonarQube Server versions also block private addresses: check this when upgrading SonarQube.

## The `travel-plan` job

Multibranch Pipeline, created in the UI (exported config comes with TP-29).

| Setting | Value |
|---|---|
| Source | GitHub, `ayoubnachti/travel-plan`, credential `github-app-travel-plan` |
| Branches | built, except branches that are also filed as PRs |
| Pull requests (origin and forks) | built **merged with the target branch** |
| Fork PRs trust | only users with write or admin permission |
| Jenkinsfile | `Jenkinsfile` at the repo root |
| Status check | `continuous-integration/jenkins/pr-merge` |

Names a Jenkinsfile uses:

```groovy
agent { label 'backend' }
tools { jdk 'jdk25' }          // only on agent-backend
withSonarQubeEnv(installationName: 'sonarqube', credentialsId: 'sonar-travel-plan') {
  sh './mvnw -B verify org.sonarsource.scanner.maven:sonar-maven-plugin:5.9.0.7382:sonar -Dsonar.projectKey=travel-plan-<service>'
}
timeout(time: 5, unit: 'MINUTES') { waitForQualityGate abortPipeline: true }
sh 'gitleaks git --no-banner --redact .'   // only on agent-backend
```

Smoke tests: PR #50 (TP-8: agent, JDK 25, status check) and the TP-54 smoke PR (Gitleaks, Sonar analysis, quality gate through the signed webhook).

## How to change the configuration

Rule: **never change Manage Jenkins or plugins in the UI.** Configuration as Code overwrites UI changes on the next restart, and plugins installed in the UI disappear on the next upgrade.

1. Edit `casc.yaml`, `plugins.txt` or a Dockerfile in the config folder.
2. Check the YAML: `python3 -c 'import yaml; yaml.safe_load(open("casc.yaml"))'`.
3. Check that no build is running (busy executors must be 0):

   ```bash
   $DC exec -T jenkins sh -c 'curl -s -u "$JENKINS_ADMIN_ID:$JENKINS_ADMIN_PASSWORD" "http://localhost:8080/computer/api/json?tree=busyExecutors"'
   ```

4. Tag the current image for rollback: `docker tag jenkins-controller:local jenkins-controller:<date>-before`.
5. Rebuild and restart only what changed:

   ```bash
   $DC build jenkins && $DC up -d --no-deps jenkins          # controller
   $DC build agent-backend && $DC up -d --no-deps agent-backend
   ```

6. Check the log: `$DC logs jenkins 2>&1 | grep -Ei 'SEVERE|ConfiguratorException'` must print nothing.
7. Commit the change in the config repo.

Never start the whole project with a plain `docker compose up -d`: that would also start `mongo-test`.
Avoid restarts around **03:45 UTC**: a buy-01 job still runs a nightly Sonar analysis then.

To find the right YAML keys, read the instance's own schema:

```bash
$DC exec -T jenkins sh -c 'curl -s -u "$JENKINS_ADMIN_ID:$JENKINS_ADMIN_PASSWORD" http://localhost:8080/configuration-as-code/schema' > /tmp/casc-schema.json
```

## How to upgrade Jenkins or plugins

1. Back up (see below).
2. Change the `FROM` line in `Dockerfile.controller`.
3. Ask the update center for that core version which plugin versions exist:

   ```bash
   docker run --rm -v "$PWD/plugins.txt:/tmp/p.txt:ro" --entrypoint jenkins-plugin-cli \
     jenkins/jenkins:<new-tag> --plugin-file /tmp/p.txt --no-download --available-updates --output txt
   ```

4. Check every security-critical pin against the Jenkins security advisories. The tool above did **not** show security warnings in TP-8, so do not rely on it.
5. Build the image. List the plugins inside it and compare with the running ones.
6. Stop the controller, empty `/var/jenkins_home/plugins` (the image never overwrites plugins that already exist), start it again. The image copies its plugins in.
7. Check: version header, log, Manage Jenkins page (no security warnings), agents online.

## Secrets

All secrets live in `jenkins/.env` on the server. The file is git-ignored.

Read one value only:

```bash
grep '^KEY=' .env | cut -d= -f2-
```

Do **not** run `source .env` or `set -a; source .env`: it runs the file as shell code, puts every secret into your shell, and Docker Compose then prefers those old shell values over a changed `.env`.
Do **not** `cat .env`.

New keys added in TP-8: `JENKINS_YOUSSEF_PASSWORD`, `GITHUB_APP_ID`, `GITHUB_APP_KEY_B64` (PKCS#8 key, base64), `GITHUB_WEBHOOK_SECRET`, `SONAR_TRAVEL_PLAN_TOKEN`, `SONAR_YOUSSEF_PASSWORD`. Added in TP-54: `SONAR_WEBHOOK_SECRET`.

Rotation:

| Secret | How |
|---|---|
| Jenkins passwords | New value in `.env`, then `$DC up -d --no-deps --force-recreate jenkins` |
| Sonar tokens | Generate a new token in Sonar, put it in `.env`, recreate the controller, then revoke the old token |
| GitHub App key | Generate a new key in the App settings, convert with `openssl pkcs8 -topk8 -nocrypt`, base64 into `.env`, recreate, delete the old key on GitHub |
| Sonar `admin` password | My Account in Sonar. A password change does **not** revoke tokens |
| Sonar webhook secret | New value in `.env`, `api/webhooks/update` with the new `secret` on the 7 projects, then recreate the controller |

## Verify

```bash
# core version
$DC exec -T jenkins curl -s -o /dev/null -D - http://localhost:8080/login | grep -i '^x-jenkins:'
# agents online
$DC exec -T jenkins sh -c 'curl -s -u "$JENKINS_ADMIN_ID:$JENKINS_ADMIN_PASSWORD" "http://localhost:8080/computer/agent-backend/api/json?tree=offline"'
# Youssef: job 200, configure 403, buy-01 job 404
$DC exec -T jenkins sh -c 'for p in /job/travel-plan/ /job/travel-plan/configure /job/mr-jenk/; do
  echo "$p $(curl -s -o /dev/null -w "%{http_code}" -u "Jaouhar-Yossef:$JENKINS_YOUSSEF_PASSWORD" "http://localhost:8080$p")"; done'
# CI Sonar token: valid, travel-plan 200, buy-01 read only
$DC exec -T jenkins sh -c 'curl -s -u "$SONAR_TRAVEL_PLAN_TOKEN:" http://sonarqube:9000/api/authentication/validate'
# Gitleaks for the build user
$DC exec -T -u jenkins agent-backend gitleaks version
```

Webhook deliveries (needs a Sonar admin token in `T`): `api/webhooks/deliveries?componentKey=travel-plan-user` must show `success: true`, HTTP 200.

The smoke test was PR #50 (closed): it ran on `agent-backend` with JDK 25.0.5.1, `./mvnw -v` reported Java 25, `docker version` worked, and GitHub got the `pr-merge` status.

## Backup and restore

Back up with the controller stopped:

```bash
BK=~/backups/<date>; mkdir -p "$BK" && chmod 700 "$BK"
$DC stop jenkins
docker run --rm --user 0 --network none --entrypoint tar \
  -v jenkins_jenkins_home:/src:ro -v "$BK":/backup \
  jenkins-controller:local --numeric-owner -C /src -czf /backup/jenkins_home.tgz .
cp -a .env casc.yaml plugins.txt Dockerfile.controller agent-backend "$BK/"
```

Restore:

```bash
$DC stop jenkins
docker run --rm --user 0 --network none --entrypoint sh \
  -v jenkins_jenkins_home:/dst -v "$BK":/backup:ro jenkins-controller:local \
  -c 'find /dst -mindepth 1 -delete && tar --numeric-owner -C /dst -xzf /backup/jenkins_home.tgz'
docker tag <rollback-image-tag> jenkins-controller:local
$DC up -d --no-deps jenkins
```

`credentials.xml` and `secrets/` only work together: always restore the whole volume.

## Risks and known warnings

- **`docker.sock` on `agent-backend`.** Builds can control the host's Docker, which is root on the host. Accepted because builds need Docker. Mitigation: only PRs from users with write access run their Jenkinsfile, the agent is reached only by the controller, and Youssef has no Configure or Replay.
- **buy-01 app containers have no memory limit.** One leak could starve the Travel-Plan stack. To handle in TP-27.
- **Build warning `SecretsUsedInArgOrEnv` for `CASC_STRICT_SECRET_RESOLUTION`.** False positive: the variable is an on/off switch, not a secret.
- **Docker engine 29.8.1, CLI in the agent 29.9.2.** Works: the CLI negotiates the API version.
- **Memory after TP-8 (idle):** CI stack 4.0 GiB (SonarQube 2.9 GiB), host 14 GiB available. Plan about 7 GiB for CI during builds.
- **Old rollback images** (`*-pre-tp8`, `*-tp8-step*`) use a few GB. Delete them after TP-8 is merged and checked.

## Decisions (TP-8)

| Decision | Reason |
|---|---|
| Pin direct plugins and security-critical dependencies, not a full lockfile | Covers what advisories hit, keeps the file small |
| Empty `plugins/` on upgrade instead of `PLUGINS_FORCE_UPGRADE` | Deterministic; the force-upgrade version compare has a known bug (JENKINS-69327) |
| Youssef's rights on the `travel-plan` job only | Least privilege; the server also hosts buy-01 |
| Keep `docker.sock`, restrict fork PRs | Builds need Docker; trust only users with write access |
| GitHub App, not a personal token | Finer permissions, not tied to one person, better rate limits |
| PRs built merged with `main` | Tests the result of the merge; one status name for all PRs |
| Sonar projects pre-created as private | No Create Projects right for CI; buy-01 untouched |
| CI Sonar token = user token of a scan-only user | Works on the 7 projects only; a global analysis token would also work on buy-01 |
| Global Execute Analysis only for `sonar-administrators` | Every account had it through `sonar-users` |
| `sonar-users` keeps read only on buy-01 projects | Removes issue and hotspot changes, keeps buy-01 results visible |
| Admin credentials rotated at the end of TP-8 | The shared admin logins from buy-01 were known to more people |
| Gitleaks baked into the agent image (TP-54) | The agent uses the host's Docker socket, so `docker run -v $PWD` would mount a host path, not the workspace |
| Quality-gate webhook per project, with a secret (TP-54) | buy-01 unchanged; the receiving URL is public through Caddy |
| `sonar-webhook-secret` GLOBAL, not SYSTEM (TP-54) | The pipeline step needs it; anyone who can change a trusted Jenkinsfile can already run code on the agent |

## Follow-ups

- Check that buy-01's nightly Sonar analysis (03:47 UTC) still works with the new token.
- TP-29: move this config into the travel-plan repo and apply it with Ansible; export the `travel-plan` job config.
- Open a PR for `chore/TP-8-jenkins` in `ayoubnachti/nexus` (buy-01 housekeeping).
- Delete `~/backups/tp-8-2026-12-04` and the rollback images after TP-8 is merged and checked.
- Add the required status check `continuous-integration/jenkins/pr-merge` after TP-7 is merged.
