# CI server (Jenkins + SonarQube)

This page explains the CI server that builds Travel-Plan: what runs where, who can do what, and how to change, verify, back up and restore it.
It was set up in TP-8 (2026-12-04). TP-54 (2026-12-07) added Gitleaks and the SonarQube quality-gate webhook.
TP-29 (2026-12-17) moved its whole configuration into this repo (`infra/ci/`), applied by the Ansible `ci` role (ADR-010), and dropped buy-01 from it.

## Explain it in the audit

1. **What runs:** a Jenkins controller with 0 executors, two build agents (`agent-backend`: JDK 25,
   Docker CLI, Gitleaks; `agent-frontend`: Node 26.15.0), SonarQube 26.5 Community with the branch
   plugin, and its PostgreSQL. Same OCI host as the app, Compose project `jenkins`.
2. **Configuration as code:** everything is in `infra/ci/` (`casc.yaml`, `plugins.txt`, Dockerfiles,
   Compose files), applied by the Ansible `ci` role (TP-29, ADR-010). The `travel-plan` job is Job DSL
   in `casc.yaml`. A change made in the UI is put back on the next start.
3. **Who can do what:** anonymous users get nothing (403). Youssef can read, build and cancel the
   `travel-plan` job only: no Configure, Credentials, Script Console or Replay. The CI Sonar user can
   only browse and analyse the 8 private `travel-plan-*` projects.
4. **Secrets:** in `/opt/travel-plan/ci/.env` (root, `0600`), never in git. Ansible checks that every
   key is set but never writes the file. They are not in Vault yet (follow-up).
5. **GitHub and Sonar webhooks are signed.** A GitHub App installed on this repo only, with the
   smallest permissions that work. The quality-gate webhook from SonarQube has a secret too, because
   its URL is public through Caddy.
6. **Known vulnerabilities:** security-critical plugins are pinned to fixed versions (advisories checked
   up to 2026-12-09). The SonarQube image has the compromised emSign ECC Root CA - G3 removed from
   its truststore, and the build checks it (TP-9).
7. **Backup:** `jenkins_home`, the Sonar database and `.env`, taken by hand before a risky change
   (done for the TP-29 cutover, proof below). The config is in git. There is no scheduled backup
   (no cron or timer in `infra/`).
8. **Biggest accepted risk:** `agent-backend` mounts `docker.sock`, which is root on the host. Builds
   need Docker. Only PRs from users with write access run their Jenkinsfile (Risks below).

## What runs where

| Item | Value |
|---|---|
| Host | OCI instance, arm64, 4 vCPU, 23 GiB RAM, reached over Tailscale (`ubuntu@oci-demo`) |
| Config in the repo | `infra/ci/` (Compose files, Dockerfiles, `casc.yaml`, `plugins.txt`, `.env.example`) |
| Config on the server | `/opt/travel-plan/ci` (root, 0750), written by the `ci` role. Never edit it there: change the repo and run the role |
| Compose project | `jenkins` (kept from the old setup: the volumes are named after it, `jenkins_jenkins_home`, `jenkins_sonar_db`, ...) |
| Compose files | `docker-compose.yml` + `docker-compose.server.yml` (always pass both) |
| Services | `jenkins` (controller, 0 executors), `agent-backend`, `agent-frontend`, `sonarqube`, `sonar-db` |
| Jenkins URL | `https://jenkins.ayoubnachti.dev` (through Caddy on the shared `web` network, no host port) |
| Secrets | `/opt/travel-plan/ci/.env` (root, 0600). Made by hand once, never by Ansible. `.env.example` lists the keys |
| Last applied state | `/opt/travel-plan/ci/.applied`: hashes of the files the running stack was started from (written by the role) |

Use this helper for the commands below. It works from any folder: `/opt/travel-plan/ci` is root-only, so `cd` into it fails for `ubuntu`. `sudo` is needed because only root can read `.env`, and Compose reads it.

```bash
DC="sudo docker compose --project-directory /opt/travel-plan/ci -p jenkins -f /opt/travel-plan/ci/docker-compose.yml -f /opt/travel-plan/ci/docker-compose.server.yml"
```

Two rules for commands on this page:

- Every `$DC exec` ends with `</dev/null`. Without it, `exec` reads the terminal: when several lines are pasted at once, the first `exec` swallows the rest and seems to hang.
- `curl` gets `-g` when the URL has `[ ]` (`tree=jobs[name]`). Without it, curl reads the brackets as a pattern, fails, and `-s` hides the error: the output is just empty.

Before TP-29 the same stack ran from `/home/ubuntu/mr-jenk/jenkins` (repo `ayoubnachti/nexus`, branch `chore/TP-8-jenkins`). That checkout is no longer used.

## Versions

| Component | Version | Why this one |
|---|---|---|
| Jenkins controller | `jenkins/jenkins:2.580.3-lts-jdk21` | Latest LTS (2026-11-25, still the latest on 2026-12-17) |
| Configuration as Code | `2153.v419360f1db_66` | Fix for SECURITY-4429 is 2148 or later |
| Job DSL | `3759.v91c1108cc4dd` | Latest (TP-29). Creates the `travel-plan` job from `casc.yaml`. No open advisory |
| Script Security | `1436.1438.v3dc5ef7d16f2` | Fix for SECURITY-4278 |
| Pipeline: Groovy (`workflow-cps`) | `4403.4405.va_b_cdb_b_d0b_89f` | Fix for SECURITY-4152 |
| Git client | `6.7.2` | Fix for SECURITY-4266 (High, command injection), advisory 2026-12-09 |
| Git | `5.11.1` | Fix for SECURITY-3675/3680, advisory 2026-12-09 |
| GitHub Branch Source | `1989.v8b_98b_d4859b_7` | Fix for SECURITY-3876, advisory 2026-12-09 |
| Pipeline: Input Step | `569.v0f8e151653c2` | Fix for SECURITY-3715, advisory 2026-12-09 (a dependency, pinned on purpose) |
| Pipeline: Multibranch | `842.v3a_b_59b_57b_e6e` | Fix for SECURITY-3729 |
| Matrix Authorization Strategy | `3.3` | Not in `jenkins.war` since 2.574, must be listed |
| Backend agent | `jenkins/ssh-agent:9.9.0-jdk21` + JDK 25 from `eclipse-temurin:25.0.5.1_2-jdk-noble` + Docker CLI `docker:29.9.2-cli` | All tags pinned. JDK 21 runs the agent process; builds use the `jdk25` tool |
| Frontend agent | `jenkins/ssh-agent:9.9.0-jdk21` + Node `26.15.0` from `node:26.15.0-bookworm-slim` + `libatomic1` | TP-29: pinned (was `node:22-bookworm-slim` and `ssh-agent:jdk21`, both floating). 26.15.0 is the Node 26 LTS security release of 2026-12-09. Node 25 and later need `libatomic1` |
| Gitleaks (on `agent-backend`) | `8.30.1` in `/usr/local/bin` | Downloaded with `ADD --checksum` against the official checksums file, owned by root |
| SonarScanner for Maven (used in the Jenkinsfile) | `5.9.0.7382` | Always call it with the full version, never `sonar:sonar` |
| SonarQube | `26.5.0.122743` (community branch plugin image, TP-9 truststore fix) | Kept on 26.5, see TP-9 |
| Sonar database | `postgres:17.11@sha256:2d2b8998…` | The exact image that ran before TP-29 (was the floating `postgres:17`). A major upgrade is its own ticket |

`plugins.txt` pins the direct plugins and the security-critical dependencies. Other dependencies resolve at build time.
Security advisories checked up to 2026-12-09.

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
On the server, Compose builds this image (`build: ./sonarqube`, tag
`travel-plan/sonarqube:26.5.0.122743-tp9`) when the `ci` role runs. It goes live
in the TP-29 cutover (below), after a backup of the Sonar database.

## Access model

### Jenkins

Configured as code in `casc.yaml` (Configuration as Code, matrix-auth 3.3 syntax).

| Who | Global | `travel-plan` job | buy-01 jobs (disabled, TP-29) |
|---|---|---|---|
| Admin (`JENKINS_ADMIN_ID`) | Overall/Administer | all | all |
| `Jaouhar-Yossef` | Overall/Read | Job Read, Build, Cancel, Workspace | not visible (404) |
| anonymous | nothing (403) | nothing | nothing |

Youssef has no Configure, no Credentials, no Script Console and no Replay.
Passwords come from `.env`. Configuration as Code sets them again on every restart, so a password changed in the UI is reset.

### SonarQube

| Who | `travel-plan-*` (8 private projects) | buy-01 projects (kept, no new analyses) | Global |
|---|---|---|---|
| `jenkins-ci` (CI token) | Browse, Execute Analysis | read only | nothing |
| `travel-plan-devs` (Youssef) | Browse, See Source Code | read only | nothing |
| `sonar-users` (every account) | nothing | read only | nothing |
| `sonar-administrators` | all | all | all, including Execute Analysis |

- Permission template `travel-plan` (key pattern `travel-plan-.*`) gives these rights.
- Projects are created by an admin, not by the first analysis. CI cannot create projects.
- Project keys: `travel-plan-gateway`, `-discovery`, `-user`, `-travel`, `-booking`, `-payment`, `-catalog`, `-web`.
- The `jenkins-ci` token expires on **2027-12-04**.

#### Add a new backend module

Do this as a SonarQube admin before the first PR that touches the module: CI cannot create projects,
so that PR build fails without them.

1. Create the project `travel-plan-<module>`, private, main branch `main`.
2. Check that the permission template `travel-plan` applied (key pattern `travel-plan-.*`):
   `jenkins-ci` has Browse and Execute Analysis, `travel-plan-devs` has Browse and See Source Code.
3. Add the webhook `jenkins` → `http://jenkins:8080/sonarqube-webhook/` with the same secret as the
   other `travel-plan-*` projects (see "SonarQube quality-gate webhook" below and "Secrets").
4. Give it the same quality gate as the other `travel-plan-*` projects.
5. In the repo: add the module to `allModules` in the `Jenkinsfile` ("Detect Changed Modules"), in
   alphabetical order, and update the project count and keys in this doc and in `docs/ci-cd.md`.

### GitHub

- GitHub App `travel-plan-jenkins-ayoubnachti` (App ID 6060457), installed on `ayoubnachti/travel-plan` only.
- Permissions: Commit statuses read and write, Contents read, Metadata read, Pull requests read.
- Events: Push, Pull request. Webhook `https://jenkins.ayoubnachti.dev/github-webhook/`, signed with a secret (SHA-256).

### SonarQube quality-gate webhook (TP-54)

- Each of the 8 `travel-plan-*` projects has a webhook `jenkins` → `http://jenkins:8080/sonarqube-webhook/` (internal Docker URL) with a secret. buy-01 projects have none.
- Jenkins checks the signature: the `sonarqube` installation has `webhookSecretId: sonar-webhook-secret`. A Jenkinsfile only calls `waitForQualityGate`, without a secret ID.
- The credential `sonar-webhook-secret` must be **GLOBAL**: `waitForQualityGate` looks it up in the job's context, so a SYSTEM credential gives "credential could not be found" and the pipeline aborts.
- `/sonarqube-webhook/` is reachable from the internet through Caddy. The secret stops outsiders from posting a fake gate result.
- SonarQube rejects webhook URLs that point to loopback addresses (`sonar.validateWebhooks`, on). The Docker address of `jenkins` is accepted by this 26.5 Community build. Newer SonarQube Server versions also block private addresses: check this when upgrading SonarQube.


## The `travel-plan` job

Multibranch Pipeline, defined with Job DSL in the `jobs:` block of `casc.yaml` (TP-29). Jenkins creates or updates it on every start. Never change it in the UI: the next start puts the file's version back.

| Setting | Value |
|---|---|
| Name / shown as | `travel-plan` / "Travel Plan CI" |
| Source | GitHub, `ayoubnachti/travel-plan`, credential `github-app-travel-plan`, source id `1` |
| Branches | `main` and PRs only (filter `main PR-*`); branches that are also filed as PRs are skipped |
| Pull requests (origin and forks) | built **merged with the target branch** |
| Fork PRs trust | only users with write or admin permission |
| Jenkinsfile | `Jenkinsfile` at the repo root |
| Dead branches | their jobs are deleted; builds are otherwise kept |
| Re-scan | once a day (in case a webhook was missed) |
| Youssef | Job Read, Build, Cancel, Workspace (inherits the global matrix) |
| Status check | `continuous-integration/jenkins/pr-merge` |

The source id stays `1`: branch and PR jobs and their history are stored under it. A different id would re-create them.

Job DSL rules learned in TP-29:

- The script must not contain a dollar sign: JCasC would read it as a variable.
- Every constructor argument must be given. The GitHub source needs `repositoryUrl` even with `configuredByUrl(false)`; Jenkins then drops it from the saved job.
- Syntax reference for the installed plugins: `https://jenkins.ayoubnachti.dev/plugin/job-dsl/api-viewer/`.

Names a Jenkinsfile uses:

```groovy
agent { label 'backend' }
tools { jdk 'jdk25' }          // only on agent-backend
withSonarQubeEnv(installationName: 'sonarqube', credentialsId: 'sonar-travel-plan') {
  sh './mvnw -B verify org.sonarsource.scanner.maven:sonar-maven-plugin:5.9.0.7382:sonar -Dsonar.projectKey=travel-plan-<service>'
}
timeout(time: 5, unit: 'MINUTES') { waitForQualityGate abortPipeline: true }
sh 'gitleaks git --no-banner --redact .'   // only on agent-backend
// Deploy stage (main only): SSH credential travel-plan-deploy-ssh
```

## How to change the configuration

Rule: **never change Manage Jenkins, plugins or the job in the UI.** JCasC and Job DSL put the file's version back on the next start, and plugins installed in the UI disappear on the next plugin change.

1. Branch, edit `infra/ci/` (`casc.yaml`, `plugins.txt`, a Dockerfile, a Compose file).
2. Check the YAML: `python3 -c 'import yaml; yaml.safe_load(open("infra/ci/casc.yaml"))'`.
3. For `casc.yaml` or `plugins.txt`: test the controller on the laptop first (next section).
4. Check that no build is running (busy executors must be 0):

   ```bash
   $DC exec -T jenkins sh -c 'curl -s -u "$JENKINS_ADMIN_ID:$JENKINS_ADMIN_PASSWORD" "http://localhost:8080/computer/api/json?tree=busyExecutors"' </dev/null
   ```

5. From the laptop, on the branch (Ansible copies the files from your checkout; nothing needs to be pushed):

   ```bash
   scripts/ansible.sh ansible-playbook site.yml --tags ci -e ci_start=false --diff   # files + checks only
   scripts/ansible.sh ansible-playbook site.yml --tags ci --check --diff
   scripts/ansible.sh ansible-playbook site.yml --tags ci --diff
   scripts/ansible.sh ansible-playbook site.yml --tags ci                            # must be changed=0
   ```

6. Open the PR. Merge after review.

What the `ci` role does, in order:

1. Copies the files listed in `ci_files`, one by one, so a local `.env` is never copied.
2. Stops if `.env` is missing, or if a key from `.env.example` is absent, empty or `change-me`. It prints key names only.
3. Validates both Compose files with `.env` (`docker compose config`).
4. Compares the files with `.applied`. If they changed, it rebuilds the images. If `plugins.txt` or `Dockerfile.controller` changed, it first stops the controller and empties `jenkins_home/plugins` (see "How to upgrade").
5. Starts the stack (`remove_orphans`: services removed from the file are removed), waits, then checks `https://jenkins.ayoubnachti.dev/login` until it answers 200.
6. Writes `.applied`.

`-e ci_start=false` runs only steps 1 to 3 and the comparison: the running stack is not touched.
In a dry run (`--check`), step 5 is skipped when images must be rebuilt: Compose's `--dry-run` builds nothing, so it would fail on the missing new image. "Show what will change" still says what the real run will do. Jenkins never runs this role (a controller must not restart itself), and `deploy.yml` doesn't include it.

To find the right JCasC keys, read the instance's own schema:

```bash
$DC exec -T jenkins sh -c 'curl -s -u "$JENKINS_ADMIN_ID:$JENKINS_ADMIN_PASSWORD" http://localhost:8080/configuration-as-code/schema' </dev/null > /tmp/casc-schema.json
```

## Test the controller on the laptop

A wrong key in `casc.yaml` or in the Job DSL script stops Jenkins from starting. Test the image with fake secrets before any server run (Git Bash, repo root):

```bash
docker build -t ci-smoke -f infra/ci/Dockerfile.controller infra/ci
T=$(mktemp -d)
ssh-keygen -q -t ed25519 -N "" -f "$T/k"
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$T/app.pem" 2>/dev/null
{
  echo "JENKINS_ADMIN_ID=admin"
  echo "JENKINS_ADMIN_PASSWORD=smoke-admin"
  echo "JENKINS_URL=http://localhost:8090/"
  echo "AGENT_SSH_KEY_B64=$(base64 < "$T/k" | tr -d '\n')"
  echo "JENKINS_YOUSSEF_PASSWORD=smoke-y"
  echo "GITHUB_APP_ID=1"
  echo "GITHUB_APP_KEY_B64=$(base64 < "$T/app.pem" | tr -d '\n')"
  echo "GITHUB_WEBHOOK_SECRET=smoke"
  echo "TRAVEL_PLAN_DEPLOY_KEY_B64=$(base64 < "$T/k" | tr -d '\n')"
  echo "SONAR_TRAVEL_PLAN_TOKEN=smoke"
  echo "SONAR_WEBHOOK_SECRET=smoke"
} > "$T/env"
docker run -d --name ci-smoke --env-file "$T/env" -p 127.0.0.1:8090:8080 ci-smoke
sleep 90
docker logs ci-smoke 2>&1 | grep -Ei 'SEVERE|DslException|Jenkins is fully up'      # only "fully up"
curl -s -u admin:smoke-admin http://localhost:8090/job/travel-plan/config.xml          # compare with the server's
docker rm -f ci-smoke && rm -rf "$T"
```

Every value is fake. The repository scan fails (fake GitHub App): that is expected, the job config is written before any scan.
If it fails, `docker logs ci-smoke 2>&1 | grep -n -m1 -A25 'Failed to execute script'` shows the cause.

## How to upgrade Jenkins or plugins

1. Change the `FROM` line in `Dockerfile.controller` and/or `plugins.txt`.
2. Ask the update center which plugin versions exist for that core:

   ```bash
   docker run --rm -v "$PWD/infra/ci/plugins.txt:/tmp/p.txt:ro" --entrypoint jenkins-plugin-cli \
     jenkins/jenkins:<new-tag> --plugin-file /tmp/p.txt --no-download --available-updates --output txt
   ```

3. Check every security-critical pin against the Jenkins security advisories. The tool above did **not** show security warnings in TP-8, so do not rely on it.
4. Test on the laptop, back up `jenkins_home` (below), then run the role.

The image never overwrites a plugin that already exists in `jenkins_home/plugins`. So when `plugins.txt` or `Dockerfile.controller` changed, the role stops the controller and empties that folder (with the base image from the `FROM` line). The new image then copies its own plugins in on start. Never use `PLUGINS_FORCE_UPGRADE`: its version compare has a known bug (JENKINS-69327).

## Secrets

All secrets live in `/opt/travel-plan/ci/.env` (root, 0600). Ansible checks the keys but never writes the file.

Read one value only:

```bash
sudo grep '^KEY=' /opt/travel-plan/ci/.env | cut -d= -f2-
```

Do **not** `source` or `cat` it: `source` runs the file as shell code and puts every secret into your shell.

Add or replace one value without showing it. Run each command alone, then paste the value at the prompt:

```bash
sudo sed -i '/^KEY=/d' /opt/travel-plan/ci/.env
sudo bash -c 'read -rsp "value: " v; echo; printf "KEY=%s\n" "$v" >> /opt/travel-plan/ci/.env'
```

| Key | Used for |
|---|---|
| `JENKINS_ADMIN_ID`, `JENKINS_ADMIN_PASSWORD` | Admin account |
| `JENKINS_URL` | Public URL, GitHub webhook endpoint |
| `AGENT_SSH_KEY_B64`, `AGENT_SSH_PUBKEY` | Controller → agents SSH |
| `JENKINS_YOUSSEF_PASSWORD` | Youssef's Jenkins login |
| `GITHUB_APP_ID`, `GITHUB_APP_KEY_B64`, `GITHUB_WEBHOOK_SECRET` | GitHub App and signed webhooks (TP-8) |
| `TRAVEL_PLAN_DEPLOY_KEY_B64` | Credential `travel-plan-deploy-ssh`: the `deploy` user's private key (TP-25; in JCasC since TP-29) |
| `SONAR_DB_PASSWORD` | Sonar database |
| `SONAR_TRAVEL_PLAN_TOKEN` | Credential `sonar-travel-plan` (`jenkins-ci` user, expires 2027-12-04) |
| `SONAR_WEBHOOK_SECRET` | Credential `sonar-webhook-secret` (TP-54) |

Removed in TP-29 (buy-01): `GIT_USERNAME`, `GIT_TOKEN`, `APP_ENV_B64`, `NOTIFY_EMAIL`, `SMTP_USERNAME`, `SMTP_APP_PASSWORD`, `SONAR_TOKEN`, `NEXUS_CI_USER`, `NEXUS_CI_PASSWORD`, `JENKINS_PORT`. `SONAR_YOUSSEF_PASSWORD` is not read by any file: it lives in the password manager.

Rotation:

| Secret | How |
|---|---|
| Jenkins passwords | New value in `.env`, then `$DC up -d --no-deps --force-recreate jenkins` |
| Sonar token | Generate a new token in Sonar, put it in `.env`, recreate the controller, then revoke the old token |
| GitHub App key | Generate a new key in the App settings, convert with `openssl pkcs8 -topk8 -nocrypt`, base64 into `.env`, recreate, delete the old key on GitHub |
| Deploy key | New key pair; public key into `infra/ansible/inventories/prod/deploy.pub` and run `site.yml` (common role); private key base64 into `.env`; recreate the controller |
| Sonar `admin` password | My Account in Sonar. A password change does **not** revoke tokens |
| Sonar webhook secret | New value in `.env`, `api/webhooks/update` with the new `secret` on the 8 projects, then recreate the controller |

## Verify

Safe to paste in one go (see the two rules under "What runs where").

```bash
# core version
$DC exec -T jenkins curl -s -o /dev/null -D - http://localhost:8080/login </dev/null | grep -i '^x-jenkins:'
# start log: only "fully up", no SEVERE or exception
$DC logs jenkins 2>&1 </dev/null | grep -Ei 'SEVERE|ConfiguratorException|DslException|fully up' | tail -5
# plugins with security fixes (email-ext must be None)
$DC exec -T jenkins sh -c 'curl -sg -u "$JENKINS_ADMIN_ID:$JENKINS_ADMIN_PASSWORD" "http://localhost:8080/pluginManager/api/json?depth=1&tree=plugins[shortName,version]"' </dev/null \
  | python3 -c 'import sys,json; p={x["shortName"]:x["version"] for x in json.load(sys.stdin)["plugins"]}; [print(k,p.get(k)) for k in ["git-client","git","github-branch-source","pipeline-input-step","job-dsl","email-ext"]]'
# agents online
$DC exec -T jenkins sh -c 'for a in agent-backend agent-frontend; do echo "$a $(curl -s -u "$JENKINS_ADMIN_ID:$JENKINS_ADMIN_PASSWORD" "http://localhost:8080/computer/$a/api/json?tree=offline")"; done' </dev/null
# credentials: only the travel-plan ones
$DC exec -T jenkins sh -c 'curl -sg -u "$JENKINS_ADMIN_ID:$JENKINS_ADMIN_PASSWORD" "http://localhost:8080/credentials/store/system/domain/_/api/json?tree=credentials[id]"' </dev/null; echo
# job: branch and PR jobs with their build numbers
$DC exec -T jenkins sh -c 'curl -sg -u "$JENKINS_ADMIN_ID:$JENKINS_ADMIN_PASSWORD" "http://localhost:8080/job/travel-plan/api/json?tree=jobs[name,lastBuild[number]]"' </dev/null; echo
# Youssef: job 200, configure 403, a buy-01 job 404
$DC exec -T jenkins sh -c 'for p in /job/travel-plan/ /job/travel-plan/configure /job/mr-jenk/; do echo "$p $(curl -s -o /dev/null -w "%{http_code}" -u "Jaouhar-Yossef:$JENKINS_YOUSSEF_PASSWORD" "http://localhost:8080$p")"; done' </dev/null
# frontend agent Node, Gitleaks on the backend agent
$DC exec -T -u jenkins agent-frontend node -v </dev/null
$DC exec -T -u jenkins agent-backend gitleaks version </dev/null
# CI Sonar token valid
$DC exec -T jenkins sh -c 'curl -s -H "Authorization: Bearer $SONAR_TRAVEL_PLAN_TOKEN" http://sonarqube:9000/api/authentication/validate' </dev/null; echo
# Sonar up, emSign G3 absent from the running JVM truststore (must print 0)
$DC exec -T jenkins curl -s http://sonarqube:9000/api/system/status </dev/null; echo
$DC exec -T sonarqube sh -c 'keytool -list -v -cacerts -storepass changeit | grep -c "86:A1:EC:BA:08:9C:4A:8D"' </dev/null
# Sonar row counts (projects, users, tokens)
$DC exec -T sonar-db sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -tAc "select (select count(*) from projects), (select count(*) from users), (select count(*) from user_tokens)"' </dev/null
```

Webhook deliveries (needs a Sonar admin token in `T`): `api/webhooks/deliveries?componentKey=travel-plan-user` must show `success: true`, HTTP 200.

## Backup and restore

The config files are in git. Only `jenkins_home`, the Sonar database and `.env` need a backup.

Back up `jenkins_home` with the controller stopped:

```bash
BK=~/backups/<date>; mkdir -p "$BK" && chmod 700 "$BK"
$DC stop jenkins
sudo docker run --rm --user 0 --network none --entrypoint tar \
  -v jenkins_jenkins_home:/src:ro -v "$BK":/backup \
  jenkins/jenkins:2.580.3-lts-jdk21 --numeric-owner -C /src -czf /backup/jenkins_home.tgz .
$DC start jenkins
sudo cp /opt/travel-plan/ci/.env "$BK/env" && sudo chown "$USER" "$BK/env" && chmod 600 "$BK/env"
```

Sonar database (same PostgreSQL version on both sides, so a dump is enough):

```bash
$DC exec -T sonar-db sh -c 'pg_dump -U "$POSTGRES_USER" -Fc "$POSTGRES_DB"' </dev/null > "$BK/sonar.dump"
$DC exec -T sonar-db pg_restore --list < "$BK/sonar.dump" | grep -c 'TABLE DATA'   # must be > 0
```

Restore `jenkins_home`:

```bash
$DC stop jenkins
sudo docker run --rm --user 0 --network none --entrypoint sh \
  -v jenkins_jenkins_home:/dst -v "$BK":/backup:ro jenkins/jenkins:2.580.3-lts-jdk21 \
  -c 'find /dst -mindepth 1 -delete && tar --numeric-owner -C /dst -xzf /backup/jenkins_home.tgz'
$DC start jenkins
```

`credentials.xml` and `secrets/` only work together: always restore the whole volume.

## TP-29 cutover (2026-12-17)

The stack moved from `~/mr-jenk/jenkins` (nexus `eb09ec3`) to `/opt/travel-plan/ci` in one window. Same Compose project and volumes, so jobs, builds and Sonar data stay.

Done before the window (2026-12-17):

- `.env` created: the old file plus `TRAVEL_PLAN_DEPLOY_KEY_B64`. The key's fingerprint matches the `deploy` user's `authorized_keys`.
- File-only runs with `-e ci_start=false`: dry run, real run, re-run `changed=0`. Secrets check and Compose check passed. The role reported "Rebuild images: True. Replace controller plugins: True".

Window (no build running; Jenkins down about 5 minutes, Sonar about 3):

1. Backup, with the old paths for the last time: `cd ~/mr-jenk/jenkins && OLD="docker compose -f docker-compose.yml -f docker-compose.server.yml"`. Take the `jenkins_home` tarball and the Sonar `pg_dump` as in "Backup and restore", with `$OLD` instead of `$DC`. Write down the Sonar row counts of `projects`, `users` and `user_tokens`.
2. Rollback tags: `docker tag jenkins-controller:local jenkins-controller:pre-tp29`, and the same for `jenkins-agent-backend:local` and `jenkins-agent-frontend:local`.
3. Disable the buy-01 jobs in the UI (admin): `Nexus`, `buy-02`, `mr-jenk`, `safe-zone` → Disable.
4. Remove the buy-01 keys from `.env` (list in "Secrets").
5. From the laptop: `site.yml --tags ci --check --diff`, then the real run, then the re-run (`changed=0`).
6. Verify: all of "Verify", the Sonar counts equal to step 1, the `travel-plan` job still has its build history, and a PR build of the TP-29 PR is green.

Rollback: `cd ~/mr-jenk/jenkins`, restore `jenkins_home` from step 1 (it holds the old plugins), tag the `pre-tp29` images back to `:local`, then `$OLD up -d --no-build jenkins agent-backend agent-frontend sonarqube sonar-db`. The Sonar database needs no restore: same PostgreSQL image, and SonarQube 26.5 to 26.5 runs no migration.

Proof (2026-12-17, branch `chore/TP-29-ci-config`):

- Backups 20:08: `jenkins_home.tgz` 299 MB (controller stopped), `sonar.dump` 15.6 MB (125 data tables). Sonar counts before: projects 21, users 3, tokens 3.
- Rollback tags `jenkins-controller`, `jenkins-agent-backend`, `jenkins-agent-frontend` `:pre-tp29` (same ids as `:local`). buy-01 jobs `Nexus`, `buy-02`, `mr-jenk`, `safe-zone` disabled. `.env` down to the 13 keys of `.env.example`.
- First dry run failed: Compose's `--dry-run` could not simulate the new Sonar image. Nothing changed (all containers kept their uptimes). The role now skips that step in a dry run when images must be rebuilt.
- Real run: `ok=18 changed=4 failed=0`, under 3 minutes: controller stopped, plugins emptied, images built on arm64, stack recreated, `mongo-test` removed, Jenkins answered through Caddy after one retry ("fully up" 20:35:36), `.applied` written.
- Re-run: `changed=0` ("Rebuild images: False. Replace controller plugins: False").
- Verify: Jenkins 2.580.3, no SEVERE. Plugins git-client 6.7.2, git 5.11.1, github-branch-source 1989.v8b_98b_d4859b_7, pipeline-input-step 569.v0f8e151653c2, job-dsl 3759.v91c1108cc4dd, email-ext absent. Both agents online. Credentials: `agent-ssh-key`, `github-app-travel-plan`, `github-webhook-secret`, `sonar-travel-plan`, `travel-plan-deploy-ssh`, `sonar-webhook-secret` (no buy-01 ones). Job history kept (`main` #26, PR jobs with their numbers). Youssef 200 / 403 / 404. Node v26.15.0, Gitleaks 8.30.1. Sonar token valid, Sonar 26.5 UP on `travel-plan/sonarqube:26.5.0.122743-tp9`, emSign G3 count 0, counts after 21 / 3 / 3 (unchanged).

## Risks and known warnings

- **`docker.sock` on `agent-backend`.** Builds can control the host's Docker, which is root on the host. Accepted because builds need Docker. Mitigation: only PRs from users with write access run their Jenkinsfile, the agent is reached only by the controller, and Youssef has no Configure or Replay.
- **The deploy key is GLOBAL (TP-29).** Any job on this controller could use it. Only the `travel-plan` job runs here (the buy-01 jobs are disabled and their credentials removed). A PR's Jenkinsfile could already use it from the job's own store, so the exposure is the same as before. A new job on this controller needs the same trust review.
- **CI secrets are in a file, not in Vault.** Root only, never in git. Moving them to Vault is a follow-up.
- **Build warning `SecretsUsedInArgOrEnv` for `CASC_STRICT_SECRET_RESOLUTION`.** False positive: the variable is an on/off switch, not a secret.
- **Docker engine 29.8.1, CLI in the agent 29.9.2.** Works: the CLI negotiates the API version.
- **Memory (idle, TP-8):** CI stack 4.0 GiB (SonarQube 2.9 GiB). Plan about 7 GiB for CI during builds.
- **OS packages in the agent images are not pinned** (`libatomic1` from apt). The base image tags are.

## Decisions

TP-8:

| Decision | Reason |
|---|---|
| Pin direct plugins and security-critical dependencies, not a full lockfile | Covers what advisories hit, keeps the file small |
| Empty `plugins/` on upgrade instead of `PLUGINS_FORCE_UPGRADE` | Deterministic; the force-upgrade version compare has a known bug (JENKINS-69327) |
| Youssef's rights on the `travel-plan` job only | Least privilege |
| Keep `docker.sock`, restrict fork PRs | Builds need Docker; trust only users with write access |
| GitHub App, not a personal token | Finer permissions, not tied to one person, better rate limits |
| PRs built merged with `main` | Tests the result of the merge; one status name for all PRs |
| Sonar projects pre-created as private | No Create Projects right for CI |
| CI Sonar token = user token of a scan-only user | Works on the 8 projects only |
| Gitleaks baked into the agent image (TP-54) | The agent uses the host's Docker socket, so `docker run -v $PWD` would mount a host path, not the workspace |
| Quality-gate webhook per project, with a secret (TP-54) | The receiving URL is public through Caddy |
| `sonar-webhook-secret` GLOBAL, not SYSTEM (TP-54) | The pipeline step needs it |

TP-29 (ADR-010 amendment):

| Decision | Reason |
|---|---|
| Config in `infra/ci/`, applied by the Ansible `ci` role | One source of truth, reviewed in PRs, rebuilt with one run (ADR-010) |
| buy-01 dropped from the CI config; its jobs disabled, its Sonar projects kept | Its CI was already frozen since TP-3 (Nexus stopped); its credentials don't belong in this public repo |
| `travel-plan` job as Job DSL in `casc.yaml` | A fresh `jenkins_home` gets the job with zero clicks; an exported `config.xml` is hard to read and breaks on plugin upgrades |
| Deploy key in JCasC, GLOBAL | Job DSL replaces the job's own store; same exposure in practice (see Risks) |
| Secrets stay in `.env` on the server | Moving them to Vault is a bigger change; the role checks the keys |
| Compose project name `jenkins` kept | The volumes are named after it |
| The role compares with `.applied`, not with "did the copy change" | A test run (`ci_start=false`) must not hide a change from the next real run |

## Follow-ups

- `frontend/Dockerfile` builds the `web` image with Node 22.23.4: move it to 26 like CI (ADR-006 says the image builds with the CI version).
- Revoke the buy-01 Sonar token (`jenkins-buy01`) and its GitHub and Nexus credentials at the source.
- Mark the `jenkins/` folder in `ayoubnachti/nexus` as superseded (README note), and remove `~/mr-jenk` after a few weeks.
- Move the CI secrets into Vault.
- Delete `~/backups/tp-8-2026-12-04` and the `*pre-tp8*` / `*tp8-step*` rollback images if they are still there.
