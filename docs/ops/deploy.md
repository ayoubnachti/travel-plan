# Deploy on the server

The Ansible `app` role builds and runs Travel-Plan on the OCI server with Docker Compose.
`https://travel.ayoubnachti.dev` goes through Caddy to the two gateways, then to the services.
Decisions: ADR-021 (images and Compose, amended in TP-25), ADR-016 (secrets, amended in TP-25),
ADR-011 (Ansible), ADR-003 (replicas).

## Explain it in the audit

1. Ansible checks out one commit on the server and builds the images there, tagged with that commit. There is no registry.
2. Compose runs 2 gateways, 2 replicas of each service, Eureka, PostgreSQL, Neo4j, Elasticsearch (phase 2, TP-101), RabbitMQ, the admin dashboard (`web`), and Tempo and Grafana for traces (TP-32, [observability.md](../observability.md)), all hardened (ADR-017). Nothing publishes a port: only Caddy is reachable from the internet. Caddy sends `/api/*` to the gateways and everything else to `web`.
3. Passwords live in Vault. Each service gets only its own Vault login (AppRole) and reads only its own secrets.
4. The databases are provisioned from Vault: one database and one user per service, and a user can't open another service's database.
5. A second run changes nothing (`changed=0`). The last task calls the public URL, so a run only passes if the app really answers.
6. Jenkins deploys every green build of `main` with the same playbook (paused from 2026-12-20 to 2027-01-01, during the phase 1 audits, see [Jenkins](#jenkins)). It holds only the deploy SSH key, no Vault token: creating a Vault login is the same as using it, so only the root token does that.

## What runs

| What | Value |
|---|---|
| Playbooks | `deploy.yml` (app role only, used by Jenkins) and `site.yml` (whole server, tag `app`) |
| Code on the server | `/opt/travel-plan/src`: git checkout of `app_version` (default `main`) |
| Images | `travel-plan/<service>:<commit, 12 chars>` (7 Spring services with `catalog` + `web`), built with `docker compose build`, only when missing |
| Compose file | `/opt/travel-plan/app/compose.yaml`, from `roles/app/templates/compose.yaml.j2`. Project `travel-plan` |
| Containers | `travel-plan-discovery-1`, `travel-plan-discovery-2` (two Eureka peers, TP-28), `travel-plan-gateway-1/2`, `travel-plan-{user,travel,booking,payment,catalog}-1/2`, `travel-plan-{postgres,neo4j,elasticsearch,rabbitmq}-1`, `travel-plan-web-1`, `travel-plan-{tempo,grafana}-1` (TP-32, on `obs` only, no published port) |
| Memory limits | Spring services 512M each (`app_spring_memory`), heap 60% (`-XX:MaxRAMPercentage=60` in `backend/Dockerfile`): raised from 384M and 75% in TP-109 (2027-01-01), because `user`, `travel`, `booking` and `payment` sat at 93–96% of 384M at idle (ADR-021 amendment). Dev stays at 384M. Data stores: [data-stores.md](data-stores.md#memory-measured-in-dev-2026-12-06-idle). Tempo 512M (`app_tempo_memory`). Grafana 768M (`app_grafana_memory`): raised from 512M on 2026-12-19, because it used 477 MiB of 512 MiB (93%) at idle, 22 min after start (no restart, not OOM-killed). Elasticsearch 1G (heap 512m, same as dev), `catalog` like the others. Measured on the server on 2027-01-01 (before TP-109): Elasticsearch at 88%, `catalog` at 83% of 384M ([server-baseline.md](server-baseline.md#measured-2027-01-01-phase-2)). Measurements: [server-baseline.md](server-baseline.md) |
| Networks | `travel-plan-edge` (Caddy + gateways + web, made by the caddy role), `travel-plan_app` (fixed subnet `10.250.25.0/24`), `travel-plan-data` (internal, made by the vault role), `travel-plan_obs` |
| Vault logins | `/opt/travel-plan/app/vault/<service>.env` (root only, `0600`): role_id + secret_id of that service only |
| Data store passwords | `/opt/travel-plan/app/secrets/{postgres_password,neo4j_auth,grafana_admin_password,elastic_password}` (`0400`, owned by the container user; Grafana uid 472, Elasticsearch uid 1000), from Vault `secret/infra/*` |
| Volumes | `travel-plan_postgres-data`, `travel-plan_neo4j-data`, `travel-plan_neo4j-logs`, `travel-plan_elasticsearch-data`, `travel-plan_rabbitmq-data`, `travel-plan_tempo-data` (7 days of traces), `travel-plan_grafana-data` |
| Mounted config | `tempo/tempo.yaml` and `grafana/provisioning/` from the checkout (read-only): a change needs a restart, see Known limits |

The gateway replica count is one variable, `gateway_replicas` in `inventories/prod/group_vars/oci.yml`.
The caddy role uses it for its upstreams and the app role for the replicas, so they can't disagree.

## What a run does

1. **Code and images:** clone or update the checkout, then build only the images this commit doesn't have yet.
2. **Host files:** write `compose.yaml`. Create a Vault login file for each service that has none (new secret_id). Create the password files if missing. Files that exist are never rewritten, so containers are not recreated for nothing.
3. **Data stores:** `docker compose up --wait` for PostgreSQL, Neo4j, RabbitMQ and Elasticsearch. Elasticsearch needs no provisioning (its login is the built-in `elastic` user, password file read on the first start with an empty volume), but it starts here like in `scripts/dev-up.sh`: its first boot is slow. `catalog` doesn't wait for it.
4. **Provisioning** (only with the root token, see below), the same as the dev scripts:
   - PostgreSQL: `<service>_db` owned by `<service>_svc`, password from `secret/<service>/db`, for the services with a database (`app_db_services`: not `catalog`); CONNECT revoked from PUBLIC; proof that each user opens its own database and is refused on the next one.
   - RabbitMQ: vhost `travel-plan`, `admin` (management UI), `user_svc` / `travel_svc` / `booking_svc` / `catalog_svc` with no tags, `guest` deleted. Rights come from `app_rabbitmq_permissions`.
   - Neo4j: `neo4j/constraints.cypher` (every statement is `IF NOT EXISTS`), then a check of the 5 uniqueness constraints.
5. **Everything else:** `docker compose up --wait`. Only containers whose configuration changed are recreated.
6. **Check:** `POST https://travel.ayoubnachti.dev/api/auth/refresh` without a cookie, from the machine running Ansible, through the internet, Caddy and the gateways; it must answer 401 ProblemDetail, which only `user` gives (every other API needs an ADMIN token since TP-15, docs/auth.md). The proof outputs below that use `/api/users/ping` without a token predate TP-15. Then `GET /` must return the Angular page (`<app-root>`), through Caddy and `web`.

## Admin dashboard (web)

The Angular app is a static site (ADR-019). `frontend/Dockerfile` builds it with Node `22.23.4`
(same as CI) and copies `dist/admin-dashboard/browser/` into `caddy:2.11.9-alpine`, the same pinned image
as the shared Caddy. Inside the container, Caddy (`frontend/Caddyfile`) only serves files on port 8080:
no admin API, no TLS (the shared Caddy does TLS and the security headers), and every path that is not
a file gets `index.html`, so Angular routes like `/travels` work on reload. It runs as uid 10001,
read-only, with no capabilities and a 64 MB limit, on the `edge` network only.

The browser calls the API on the same site (`/api/...`), so there is no CORS to configure.

Each provisioning script checks first and prints `CHANGED ...` only when it fixes something. That is how a re-run reports `changed=0`.

## Vault on the services

Each service container gets these variables (Spring Cloud Vault properties). Services that don't use Spring Cloud Vault yet ignore them:

| Variable | Value |
|---|---|
| `SPRING_CLOUD_VAULT_URI` | `https://vault:8200` |
| `SPRING_CLOUD_VAULT_AUTHENTICATION` | `APPROLE` |
| `SPRING_CLOUD_VAULT_APPROLE_ROLEID` / `_SECRETID` | from `vault/<service>.env` |
| `SPRING_CLOUD_VAULT_SSL_TRUSTSTORE` | `file:/etc/travel-plan/vault-ca.crt` (Vault's self-signed certificate, mounted read-only) |
| `SPRING_CLOUD_VAULT_SSL_TRUSTSTORETYPE` | `PEM` |

`catalog` also gets `ELASTICSEARCH_URIS=http://elasticsearch:9200` and `NEO4J_URI=bolt://neo4j:7687` (`app_service_env`, same as `compose.yaml`).

The data store admin passwords are in `secret/infra/{postgres,neo4j,rabbitmq,elasticsearch}`. No service policy can read `secret/infra/*`.
`catalog` reads copies of the Elasticsearch and Neo4j logins under `secret/catalog/*`, written by the vault role ([vault-server.md](vault-server.md#copied-logins-tp-101)).

## First deploy (done 2026-12-10)

Needs the root token: it creates the missing secrets and provisions the data stores.

```bash
ssh ubuntu@oci-demo true                                            # Tailscale check
read -rsp 'Vault root token: ' VAULT_TOKEN && export VAULT_TOKEN && echo
scripts/ansible.sh ansible-playbook site.yml --check --diff         # dry run
scripts/ansible.sh ansible-playbook site.yml --diff                 # real run
scripts/ansible.sh ansible-playbook site.yml --diff 2>&1 | tail -n 45   # second run: changed=0
unset VAULT_TOKEN
```

On a first deploy the dry run says *"Compose can't be checked now"*: the checkout, images and secret
files don't exist yet, so there is nothing to compare. Use `site.yml` (not `deploy.yml`) the first time:
the vault role must create `secret/infra/*` before the app role reads them.

## First deploy after the TP-32 merge (Tempo and Grafana, done 2026-12-19)

Jenkins can't create the Grafana admin password: the vault role must create `secret/infra/grafana`,
then the app role writes `secrets/grafana_admin_password` from it, and both need the root token. Run
this from the laptop right after the merge, before the first Jenkins deploy of the merge commit:

```bash
ssh ubuntu@oci-demo true
read -rsp 'Vault root token: ' VAULT_TOKEN && export VAULT_TOKEN && echo
scripts/ansible.sh ansible-playbook site.yml --tags vault,app --diff                      # vault role, then app role
scripts/ansible.sh ansible-playbook site.yml --tags vault,app --diff 2>&1 | tail -n 45    # second run: changed=0
unset VAULT_TOKEN
```

If Jenkins' Deploy stage gets there first, it stops at *"Missing on the server: [grafana_admin_password]"*
before changing anything: run the commands above, then re-run the Jenkins build. Don't run them while a
`main` build is deploying (Known limits). Afterwards, check the two traces as in
[observability.md](../observability.md) (Tempo query over SSH, Grafana through the tunnel).

Done on 2026-12-19: the Jenkins deploy of the #95 merge got there first and stopped at
`Missing on the server: ['grafana_admin_password']`, before changing anything. The commands above
created the secret and the password file; the second run gave `ok=51 changed=0 failed=0`.
Trace check on the server, same day: both traces checked, proof A (gateway → `user`) and proof B
(a travel delete through RabbitMQ to booking), see
[observability.md](../observability.md#server-proof-2026-12-19).

## First deploy of phase 2 (TP-101, done 2027-01-01)

New on the server: Elasticsearch, `catalog` × 2, its AppRole and secrets (`secret/catalog/rabbitmq`,
and copies of the Elasticsearch and Neo4j logins), `secret/infra/elasticsearch`,
`secrets/elastic_password`, the RabbitMQ user `catalog_svc`, and the Spring health check
`start_period` of 120 s. All of it needs one root-token run of `site.yml --tags vault,app`. Jenkins
can't do it (Known limits).

Done on 2027-01-01 from the laptop, with the root token and commit `338d1fd`. The PayPal sandbox app
must be in Vault first, written by hand ([vault-server.md](vault-server.md#paypal-tp-101)). Then a
dry run, a real run and a second run, all with the phase 2 commit (not the tag):

```bash
ssh ubuntu@oci-demo true
read -rsp 'Vault root token: ' VAULT_TOKEN && export VAULT_TOKEN && echo
scripts/ansible.sh ansible-playbook site.yml --tags vault,app --check --diff -e app_version=<phase 2 commit>   # dry run
scripts/ansible.sh ansible-playbook site.yml --tags vault,app --diff -e app_version=<phase 2 commit>           # real run
scripts/ansible.sh ansible-playbook site.yml --tags vault,app --diff -e app_version=<phase 2 commit> 2>&1 | tail -n 45   # second run: changed=0
unset VAULT_TOKEN
```

The 4 phase 1 databases (4 users, 2 travels, 2 bookings) were dropped first, on purpose and without
a backup. So all migrations ran on empty databases.

Proof:

```
dry run:    oci-demo : ok=43   changed=2    unreachable=0    failed=0    skipped=36   rescued=0    ignored=0
real run:   oci-demo : ok=63   changed=14   unreachable=0    failed=0    skipped=16   rescued=0    ignored=0
second run: oci-demo : ok=54   changed=0    unreachable=0    failed=0    skipped=25   rescued=0    ignored=0
```

```
user: user_db ok | travel_db denied
travel: travel_db ok | booking_db denied
booking: booking_db ok | payment_db denied
payment: payment_db ok | user_db denied
RabbitMQ: vhost travel-plan, admin + 4 service users, no guest
Neo4j: 8 uniqueness constraints
```

- 22 containers up, no restart, no OOM kill. Flyway: user V3, travel V5, booking V5, payment V2.
- 11 queues with 2 consumers each, 11 dead-letter queues, all empty.
- TLS: Let's Encrypt, valid until 2027-03-09. HTTP answers 308 to HTTPS. HSTS, `nosniff` and `DENY`
  present, no `Server` header.
- `demo-data.sh` against the server: both republish calls passed. Traveler one is offered Last
  Minute, traveler four Sahara Adventure, each with its reasons.
- By hand in the browser (Ayoub): search, one sandbox card payment, its refund.
- Memory: [server-baseline.md](server-baseline.md#measured-2027-01-01-phase-2).

## Deploy another commit by hand

```bash
ssh ubuntu@oci-demo true
scripts/ansible.sh ansible-playbook deploy.yml --check --diff -e app_version=<commit or branch>
scripts/ansible.sh ansible-playbook deploy.yml --diff -e app_version=<commit or branch>
```

Without `VAULT_TOKEN`, provisioning is skipped and nothing reads a secret. That is enough when the
secrets and data stores already exist. A new commit rebuilds the 8 images (7 Spring services + `web` since TP-101; a few minutes, the Maven
cache is kept) and recreates the Spring containers.

## Jenkins

The `Deploy` stage in the `Jenkinsfile` runs only on `main`, after every other stage is green, and only
when `AUTO_DEPLOY` is `'true'`. It was paused from 2026-12-20 to 2027-01-01, during the phase 1
audits. To pause it again, set `AUTO_DEPLOY = 'false'` in a PR.
It calls `scripts/ci-deploy.sh`, which runs `deploy.yml` in the same pinned Ansible image as `scripts/ansible.sh`:

| | Laptop (`scripts/ansible.sh`) | Jenkins (`scripts/ci-deploy.sh`) |
|---|---|---|
| Way in | Tailscale SSH to `oci-demo` | Host OpenSSH as `deploy`, at the Docker host gateway (`host.docker.internal`). Jenkins is not on Tailscale |
| SSH key | none (Tailscale) | Jenkins credential `travel-plan-deploy-ssh` |
| Host key | `known_hosts`, checked as `oci-demo` | same file, `HostKeyAlias=oci-demo` |
| Files | repo mounted into the container | `infra/ansible` + key sent on stdin (`tar`): the agent's workspace is in a Docker volume the host can't mount by path |
| Vault token | root token, only when needed | none |
| Provisioning | yes (with the root token) | no (`-e app_provision=false`) |
| Commit | `main` or `-e app_version=...` | the commit Jenkins built |

**Why Jenkins has no Vault token.** A first version gave Jenkins a token that could read role_ids and
create secret_ids, to make the login of a new service. With AppRole, a role_id plus a fresh secret_id
*is* that service's login, so the token could read every service's secrets (found in the pre-PR review,
removed before merging: the token was revoked, the policy deleted and the Jenkins credential `travel-plan-vault-deploy` deleted). Jenkins doesn't need it: the
login files stay on the server, and a new service also needs its database and RabbitMQ user, which only
a root-token run makes. A Jenkins deploy with a missing file stops with "run from the laptop with the
root token".

### Jenkins credential

- `travel-plan-deploy-ssh`: SSH Username with private key, username `deploy`, key = `~/.ssh/travel-plan-deploy`, no passphrase.

Set by JCasC since TP-29, in the global store, from `TRAVEL_PLAN_DEPLOY_KEY_B64` in the CI `.env`
([ci-server.md](ci-server.md), "Secrets"). From 2026-12-10 to TP-29 it was added by hand in the job's own store.

## After a server reboot

Vault starts sealed. Services that need Vault fail until it is unsealed:

```bash
scripts/vault-unseal.sh
scripts/ansible.sh ansible-playbook deploy.yml --diff     # brings back anything that gave up
```

## Before a demo

On the server, **don't merge to `main` shortly before or during a demo**: every merge deploys, and a
deploy means about 2 minutes of errors ([failover.md](failover.md), "Known limits").

The same on the server and on the dev stack, after any start, deploy or restart:

1. **Wait 2 minutes** after the services report healthy: Eureka and the gateway need a few refresh
   cycles before every replica gets requests.
2. **Make one payment, then cancel it.** The first call to PayPal after a restart is slow. On
   2026-12-30, on the dev stack, a create-order call took more than its 3 s limit and the page said
   "PayPal is not available right now"; the next attempt was subscribed 8 s after the click. Use a
   throwaway traveler and PayPal's
   test card ([README](../../README.md#try-a-payment)). Check My trips: "Paid … with card", then
   "refunded" after the cancel.
3. If it fails, `payment`'s log says why: `PayPal <call> failed after <n> ms: …, root cause …`, or
   `PayPal <call> answered <status>, debug_id …` ([payment-api.md](../payment-api.md)).

## Admin UIs (SSH tunnel)

Nothing publishes a port. To reach the RabbitMQ UI or Neo4j Browser, tunnel to the container address:

```bash
ssh ubuntu@oci-demo "docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}} {{end}}' travel-plan-rabbitmq-1"
MSYS_NO_PATHCONV=1 ssh -L 15672:<address>:15672 ubuntu@oci-demo     # then http://127.0.0.1:15672, user admin
```

The `admin` password is in Vault at `secret/infra/rabbitmq` (read it inside the Vault container with the root token).

Grafana (traces, TP-32) works the same way: container `travel-plan-grafana-1`, port `3000`, user `admin`,
password in Vault at `secret/infra/grafana`. Commands: [observability.md](../observability.md#grafana-ssh-tunnel).

## Proof

### Laptop runs (2026-12-10, commit `1540478`)

Dry run: `ok=59 changed=3 failed=0` (folders, checkout, Compose file; containers not checked yet).

```
run 1: oci-demo : ok=76   changed=12   unreachable=0    failed=0    skipped=20   rescued=0    ignored=0
run 2: oci-demo : ok=70   changed=0    unreachable=0    failed=0    skipped=26   rescued=0    ignored=0
```

Run 1 created the 3 `secret/infra/*` passwords, 4 Vault login files, 2 password files, built 6 images,
started the data stores, provisioned them and started everything. Vault least privilege (4/4) and the
provisioning proof:

```
user: user_db ok | travel_db denied
travel: travel_db ok | booking_db denied
booking: booking_db ok | payment_db denied
payment: payment_db ok | user_db denied
RabbitMQ: vhost travel-plan, admin + 3 service users, no guest
Neo4j: 5 uniqueness constraints
```

The URL check needed 4 retries (~20 s) on the first start: the gateways were up before `user` had
registered in Eureka. Run 2 answered at once.

Through Caddy, both `user` replicas answer:

```
$ for i in 1 2 3 4; do curl -s https://travel.ayoubnachti.dev/api/users/ping; echo; done
{"service":"user","instance":"user:2fd79fc6-e068-424d-a1e3-86076010348f"}
{"instance":"user:86c41225-f862-455e-ad9c-e57eaae944a0","service":"user"}
{"instance":"user:86c41225-f862-455e-ad9c-e57eaae944a0","service":"user"}
{"service":"user","instance":"user:2fd79fc6-e068-424d-a1e3-86076010348f"}
```

Headers (TP-26 re-check: HSTS present, no `Server` header):

```
HTTP/1.1 200 OK
Referrer-Policy: strict-origin-when-cross-origin
Strict-Transport-Security: max-age=31536000
X-Content-Type-Options: nosniff
X-Frame-Options: DENY
```

`docker ps`: 14 app containers (discovery, 2 gateways, 2 × user/travel/booking/payment, postgres, neo4j,
rabbitmq) plus `travel-plan-vault`, all healthy. buy-01 (2 weeks), Jenkins (2 days),
SonarQube (7 weeks), Caddy (2 months) and Vault (41 hours) kept their uptime: nothing else was restarted.

### Jenkins runs (2026-12-10, merge commit `d9acc2d`)

Before merging, the Vault policy run was checked twice (`site.yml --tags vault`): `changed=0`.

First `main` build after the merge (new commit: new checkout, Compose file, 6 images, Spring containers recreated):

```
==> Deploying commit d9acc2d8bfb3f990f071f088e0da4f29e3e4aada
TASK [Gathering Facts]                                          ok: [oci-demo]     <- SSH via host.docker.internal, deploy key, pinned host key
TASK [app : Stop if a secret is missing and there is no Vault token]   skipping    <- no Vault token, login files already there
TASK [app : Create the missing Vault login files]               skipping
TASK [app : Check the app answers through Caddy]                ok: [oci-demo -> localhost]   (after 10 retries, ~55 s)
    instance: user:da7990bb-8d23-4dd6-8338-e5be7762a97f
oci-demo : ok=18   changed=4    unreachable=0    failed=0    skipped=11   rescued=0    ignored=0
```

Second build of the same commit (Build Now): nothing to do, the URL answered at once, 20 s for the stage:

```
    instance: user:930d6e83-3d5a-486a-9e3f-b4a99ab3fe98
oci-demo : ok=17   changed=0    unreachable=0    failed=0    skipped=12   rescued=0    ignored=0
```

The two builds answered from the two different `user` replicas.

The first build's URL check needed 10 of its 12 tries: after the Spring containers are recreated,
the gateways still route to the old replicas until their next Eureka refresh. The check now allows
up to 2 minutes (24 tries).

### Admin dashboard (2026-12-10, branch `feat/TP-25-spa-web`, before merging)

`site.yml --tags caddy,app -e app_version=feat/TP-25-spa-web` from the laptop (the site file is only
written by `site.yml`):

```
dry run: oci-demo : ok=20   changed=3    unreachable=0    failed=0    skipped=20   rescued=0    ignored=0
run 1:   oci-demo : ok=28   changed=7    unreachable=0    failed=0    skipped=12   rescued=0    ignored=0
run 2:   oci-demo : ok=24   changed=0    unreachable=0    failed=0    skipped=16   rescued=0    ignored=0
```

Run 1: Caddy validated the whole config and reloaded (no restart), 7 images built (6 services + `web`),
Spring containers recreated, `web` started. The API check needed 9 retries (~45 s, Eureka refresh), the
dashboard check passed at once.

```
$ curl -s https://travel.ayoubnachti.dev/ | grep -o '<app-root></app-root>'
<app-root></app-root>
$ curl -s -o /dev/null -w '%{http_code}\n' https://travel.ayoubnachti.dev/travels          # Angular route on reload
200
$ curl -s -o /dev/null -w '%{http_code}\n' https://travel.ayoubnachti.dev/actuator/health  # the SPA, not the gateway
200
$ curl -sI https://travel.ayoubnachti.dev/ | grep -iE '^(HTTP|strict-transport|server|x-frame|cache-control)'
HTTP/1.1 200 OK
Cache-Control: no-cache
Strict-Transport-Security: max-age=31536000
X-Frame-Options: DENY
$ curl -s https://travel.ayoubnachti.dev/api/users/ping
{"service":"user","instance":"user:26f40921-82c7-4cb2-98b7-3ccdc8c5ad3d"}
```

No `Server` header, also not from the `web` container's own Caddy (removed by the shared Caddy).

## Known limits

- **Two Compose files.** The server file is a template in the role; the repo's `compose.yaml` is for dev. The hardening is written twice. A change to one must be copied to the other.
- **Images are built on the server.** No registry, so a build uses the shared server's CPU, and old images stay until pruned by hand (`docker image prune` for `travel-plan/*`).
- **Outage on a new commit.** All 14 Spring containers are recreated at once (no rolling update), and the gateways need their next Eureka refresh to find the new replicas: about 2 minutes of errors (measured 2 min 12 s under load on 2027-01-02; 41 s on 2026-12-14, before phase 2; ~55 s on 2026-12-10). The errors are Caddy's own 502/503 while no gateway is up. **Don't merge to `main` shortly before or during a demo:** every merge deploys. Details: `docs/ops/failover.md`.
- **The secret_id is visible in `docker inspect`** (environment variable). Only root and the `docker` group can run it, and both are already root-equivalent (ADR-017).
- **secret_ids never expire** (same lifetimes as dev, TP-24). Rotate one by deleting `vault/<service>.env` and re-running with the root token.
- **Data store admin passwords are used only on an empty volume.** Changing them in Vault doesn't change the running databases.
- **One `web` replica.** A restart of `web` means a few seconds without the dashboard; the API is not affected. The files are static, so a second replica is cheap to add later.
- **The Jenkins agent is root-equivalent on the host.** It has the Docker socket (shared with buy-01). The SSH path keeps the deploy auditable, not isolated.
- **A collaborator could read the deploy key** by changing the `Jenkinsfile` in a PR (PR builds of origin branches run the PR's `Jenkinsfile`). The key is root on the server, so only people with write access are trusted.
- **Jenkins can't add a new service.** A new service needs a root-token run from the laptop first (login file, database, RabbitMQ user).
- **Jenkins can't change RabbitMQ rights either.** When a commit changes `app_rabbitmq_permissions` (TP-17 `travel_svc`, TP-16 `user_svc` and `booking_svc` on `user.events`), the services start with the new code but the old rights: booking can't declare `user.events` and stays unhealthy. Run `site.yml --tags app` with the root token right after the merge (it provisions RabbitMQ before starting the services), then once more to see `changed=0`.
- **A change to `tempo/tempo.yaml` or `grafana/provisioning/` needs a container restart.** They are bind-mounted from the checkout, so Compose sees no change and the containers keep the old config. After the deploy: `ssh ubuntu@oci-demo "docker restart travel-plan-tempo-1"` (or `travel-plan-grafana-1`). A change to their `command:` or environment in the template is picked up by the run itself.
- **Jenkins and laptop deploys can overlap.** `disableConcurrentBuilds()` only stops two Jenkins builds. Don't deploy by hand while a `main` build is running.

## Troubleshooting

| Symptom | Cause | Fix |
|---|---|---|
| `Missing on the server: [...]. Run from the laptop with the root token` | A login or password file is missing (new service, or a Jenkins run on a fresh server) | First deploy steps above, from the laptop |
| `Check Vault is unsealed` fails | Vault sealed (reboot or restart) | `scripts/vault-unseal.sh`, then re-run |
| `Check the admin dashboard answers through Caddy` fails | `web` not healthy, or the Caddy site file still sends `/` to the gateways | `docker ps` (web healthy?), then `site.yml --tags caddy` (the site file is only written by `site.yml`, not `deploy.yml`) |
| `Check the app answers through Caddy` fails after 12 tries | A service did not register in Eureka, or Caddy can't reach the gateways | `docker ps` (all healthy?), `docker logs travel-plan-gateway-1`, `docker network inspect travel-plan-edge` (Caddy listed?) |
| `Read the secrets engines` fails, output hidden | `VAULT_TOKEN` is wrong or was pasted badly | Set it again. Git Bash: paste with right-click or Shift+Insert, not Ctrl+V. Check: `echo "${#VAULT_TOKEN}"` prints 28 |
| `Stop if the Vault token is not valid` fails | `VAULT_TOKEN` is wrong, expired or from another Vault (TP-43). No Vault login, password file or data store was changed | `echo "${#VAULT_TOKEN}"` (0 or an unexpected length = wrong variable), set the right token, re-run |
| Provisioning `FAIL Vault read <path> <field> failed` or `FAIL Vault value <path> <field> is empty` | The token can't read that secret, or the secret is missing or empty in Vault. All values are read before anything is written, so PostgreSQL and RabbitMQ were not changed (TP-43, after the Dec 16 incident) | Check the token as above; `vault kv get <path>` with the root token; re-seed the secret (vault role), then re-run |
| Provisioning `FAIL ...` lines | The proof found a problem | Re-run with `-e app_no_log=false` to see the error. That prints passwords: never keep that output |
| Dry run: "Compose can't be checked now" | New commit, image or secret file | Expected; the real run builds and starts it |
| Jenkins Deploy: `Host key verification failed` | Server key changed, or `HostKeyAlias` missing | See ansible.md, "The server's host key" |
| Jenkins Deploy: `Permission denied (publickey)` | Wrong key or username in `travel-plan-deploy-ssh` | Username must be `deploy`, key `travel-plan-deploy` |
