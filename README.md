# Travel-Plan

Infrastructure and admin dashboard for a Travel Management System: Spring Boot microservices behind an API gateway, an Angular admin UI, PostgreSQL and Neo4j, deployed with Jenkins, SonarQube, Ansible, Vault and Let's Encrypt.
Live at https://travel.ayoubnachti.dev (admin login only).

CI: every PR shows the Jenkins result in GitHub, and the check
`continuous-integration/jenkins/pr-merge` must pass before a merge. Quality gates are on the
private SonarQube projects.
No public badges: this Jenkins gives anonymous users nothing (403) and has no badge plugin
([docs/ci-cd.md](docs/ci-cd.md)).

## Architecture

```mermaid
flowchart LR
    B[Browser] -- HTTPS --> C[Caddy]
    C -- "/api/*" --> G[gateway ×2]
    C -- other paths --> W[web: Angular]
    G -. Eureka .-> E[discovery ×2]
    G --> S[user, travel, booking, payment<br/>×2 each]
    S --> PG[(PostgreSQL<br/>one database per service)]
    S -- delete events --> R[(RabbitMQ)]
    V[Vault] -. secrets .-> S
    V -. secrets .-> CT[catalog ×2<br/>phase 2]
    CT --> ES[(Elasticsearch<br/>search)]
    CT --> N[(Neo4j<br/>recommendations)]
```

Services, calls between them, one request step by step, and the limits:
[docs/architecture.md](docs/architecture.md).

## Repository layout

| Path | Contents |
|---|---|
| `backend/<service>` | One Maven project per service: `gateway`, `discovery`, `user`, `travel`, `booking`, `payment`, `catalog` (phase 2: search and recommendations) |
| `backend/Dockerfile` | Shared image recipe for all Spring services (Temurin 25 JRE, non-root uid 10001, layered jar) |
| `backend/eclipse-formatter.xml` | Java format checked by Spotless |
| `frontend/` | Angular admin dashboard, and the `web` image that serves it (Caddy) |
| `compose.yaml` / `compose.dev.yaml` | Base stack (no published ports) / local development overrides (loopback ports) |
| `neo4j/` | Neo4j constraints and indexes (`constraints.cypher`) |
| `rabbitmq/` | RabbitMQ config overrides |
| `tempo/`, `grafana/` | Tempo config (traces, 7 days) and Grafana provisioning (Tempo datasource only) |
| `vault/policies/` | Vault policies, one per service |
| `infra/ansible/` | Ansible roles and playbooks (`site.yml`, `deploy.yml`) and the pinned Ansible image |
| `infra/ci/` | Jenkins and SonarQube setup as code (`casc.yaml`, `plugins.txt`, Compose files) |
| `Jenkinsfile` | The CI/CD pipeline |
| `ci/allowed-warnings.txt` | Maven warnings CI accepts |
| `loadtest/` | k6 failover test and load test |
| `scripts/` | Developer and ops scripts |
| `docs/` | Architecture, ADRs (`docs/adr/`), runbooks (`docs/ops/`) |

Frontend setup and commands: [Frontend README](frontend/README.md).

## Getting started

### Prerequisites
- Docker Desktop (Windows/macOS) or Docker Engine (Linux), with Compose v2.
- bash (Git Bash on Windows).
- openssl (ships with Git Bash, macOS and Linux).
- JDK 25 only if you build or test a service outside Docker (`./mvnw` in `backend/<service>`).
- curl and jq only for the demo data script below (curl ships with Git Bash; Windows:
  `winget install jqlang.jq`, then open a new Git Bash).

Demo data (optional, stack running): `scripts/demo-data.sh` creates, through the gateway, 2 travel
managers, 4 travelers, 5 priced travels (2 past, 2 upcoming, "Demo — Last Minute" starting in 2
days) and their bookings: past confirmed trips, a cancelled one, and a Last Minute booking that
shows both 3-day 409s (subscribe and cancel). A script can't pay at PayPal, so the admin adds
every traveler (no payment needed); traveler three then cancels with their own token. The API
refuses a booking on a travel that has started, so for past trips the script moves the travel's
dates to the future, adds the travelers, then puts the past dates back, also when a step fails
(trap). Then it marks the 5 past bookings as paid straight in `booking_db` (price, `PAYPAL` or
`CARD`, booked 20 or 50 days before the trip, no `payment_id`), so the income statistics have data;
this step runs only on a local stack with the `postgres` container up. Safe to re-run: existing
users, travels and bookings are skipped, paid bookings are not changed again, and Last Minute's
dates are moved back to today + 2 days. It needs `USER_ADMIN_PASSWORD` (from `.env`) and
`DEMO_USER_PASSWORD` (the demo users' password, 12+ characters):
```bash
USER_ADMIN_PASSWORD=... DEMO_USER_PASSWORD=... ./scripts/demo-data.sh
```
More travels (optional): `scripts/demo-travels.sh` adds 45 upcoming travels. Run `demo-data.sh`
first. It needs `USER_ADMIN_PASSWORD` and is safe to re-run:
```bash
USER_ADMIN_PASSWORD=... ./scripts/demo-travels.sh
```
Both scripts take `API_BASE` to target another server (default: the dev gateway,
`http://127.0.0.1:8080`). There, the past bookings are not marked paid.

### Start
```bash
./scripts/dev-up.sh
```
Where `docker compose` is podman-compose (1.6.0 tested on 2026-12-19), run `./scripts/podman-up.sh` instead: it runs `dev-up.sh`, then works around podman-compose's one `--env-file`, one `--scale` and ignored `deploy.replicas`.

The script checks the prerequisites, creates `.env` from `.env.example` if it is missing,
writes the Grafana admin password to `.secrets/` (git-ignored), starts and seeds the dev Vault, starts PostgreSQL, Neo4j and RabbitMQ and provisions them
(one database and one user per service, Neo4j constraints, RabbitMQ vhost and users),
then builds and starts the stack, Elasticsearch included. It is safe to re-run.
The first run on a clean machine takes longer (image pulls, Maven downloads; not measured).
With images already built, one run took 2 min 13 s (measured 2026-12-06, before Tempo and
Grafana were added; [docs/ops/data-stores.md](docs/ops/data-stores.md)).

`user`, `travel`, `booking`, `payment` and `catalog` run 2 replicas each. To save memory, set
`SERVICE_REPLICAS=1` in your own `.env` (`.env.example` shows it); the failover test needs 2.

| What | URL |
|---|---|
| Gateway (all API traffic) | http://127.0.0.1:8080/api/... |
| Routing check (ADMIN token) | http://127.0.0.1:8080/api/{users,travels,bookings,payment-methods}/ping |
| Eureka dashboard | http://127.0.0.1:8761 |
| Vault (dev) | http://127.0.0.1:8200 |
| PostgreSQL | `127.0.0.1:5432`, `<service>_db` / `<service>_svc` |
| Neo4j Browser | http://127.0.0.1:7474, connect to `bolt://127.0.0.1:7687` |
| RabbitMQ UI | http://127.0.0.1:15672, user `admin` |
| Elasticsearch | no port: `docker compose -f compose.yaml -f compose.dev.yaml exec elasticsearch curl -u elastic http://127.0.0.1:9200`, password `ELASTIC_PASSWORD` in `.env` |
| Grafana (traces) | http://127.0.0.1:3000, user `admin` |

All ports listen on loopback only. Passwords: `.env` (admin users) and the dev Vault
(service users). Details: [docs/ops/data-stores.md](docs/ops/data-stores.md).
Schemas: [docs/schema.md](docs/schema.md).
Traces: every service sends its spans to Tempo, which has no port (query it from a container on the
`obs` network), and Grafana shows them. How to follow one request across the services and RabbitMQ:
[docs/observability.md](docs/observability.md).

### Smoke test
Wait about 60–90 s after the services report healthy (Eureka refresh cycles), then log in as the
seeded ADMIN ("Log in" below) and call a ping route with the token (the ping routes need ADMIN):
```bash
curl -s http://127.0.0.1:8080/api/users/ping -H 'Authorization: Bearer <accessToken>'
# {"instance":"user:<uuid>","service":"user"}
curl -s -o /dev/null -w '%{http_code}\n' http://127.0.0.1:8080/api/travels/ping   # no token
# 401
```
Run the first one again: the answer alternates between the 2 user replicas.

`.env` and `.env.vault` hold fake dev values only and are git-ignored.
Dev Vault details: [docs/ops/dev-vault.md](docs/ops/dev-vault.md).

### Log in

A seeded ADMIN account exists on a fresh start (ADR-013). Username `admin`; the password comes
from Vault `secret/user/admin`:

- **Dev:** `USER_ADMIN_PASSWORD` in `.env` (dev-up puts it into the dev Vault).
- **Server:** generated on the server and never written to the repo. Read it with the root token
  (steps in [docs/ops/vault-server.md](docs/ops/vault-server.md), "Admin commands by hand"):
  ```bash
  ssh ubuntu@oci-demo
  docker exec -it travel-plan-vault sh
  read -rs VAULT_TOKEN && export VAULT_TOKEN   # paste the root token (hidden), inside the container
  vault kv get -field=password secret/user/admin
  ```

```bash
curl -s http://127.0.0.1:8080/api/auth/login -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"<password>"}'
# {"accessToken":"eyJ...","tokenType":"Bearer","expiresIn":900}   + refresh cookie
curl -s http://127.0.0.1:8080/api/users/me -H 'Authorization: Bearer <accessToken>'
# {"id":"...","username":"admin","role":"ADMIN"}
```

Anyone can also sign up. The new account is a `TRAVELER`, and the answer is the same as for login:

```bash
curl -s http://127.0.0.1:8080/api/auth/register -H 'Content-Type: application/json' \
  -d '{"username":"salma","email":"salma@example.com","fullName":"Salma Idrissi","password":"<12 characters or more>"}'
```

Endpoints, tokens, cookie and known limits: [docs/auth.md](docs/auth.md). Users CRUD:
[docs/users-api.md](docs/users-api.md). Travel offers, ownership, browse and detail:
[docs/travel-api.md](docs/travel-api.md). Travelers per travel (bookings, capacity, `travel.deleted`):
[docs/booking-api.md](docs/booking-api.md). How `travel` publishes `travel.deleted` (outbox, relay, contract):
[docs/travel-events.md](docs/travel-events.md). How `user` publishes `user.deleted` and booking frees the
places: [docs/user-events.md](docs/user-events.md). Payments with PayPal or a card, the refund on cancel,
and the payment methods CRUD (Stripe marked unavailable, 409 on delete when in use):
[docs/payment-api.md](docs/payment-api.md); the pay screen: [frontend/README.md](frontend/README.md#payments).
Search and autocomplete (Elasticsearch
copy, fallback when it is down): [docs/search.md](docs/search.md).

### Try a payment

Payments use a PayPal **sandbox** app: no real money moves.

1. Put the sandbox app's keys in your own `.env`: `PAYPAL_CLIENT_ID` and `PAYPAL_CLIENT_SECRET`
   (your sandbox app on developer.paypal.com). Never a live app, and never commit
   `.env`. Then run `./scripts/dev-up.sh` again: it puts them into the dev Vault. With the fake
   values of `.env.example` the stack starts, but every payment answers 503.
2. Wait 2 minutes after the start, then make one payment first: the first call to PayPal after a
   restart is slow ([docs/ops/deploy.md](docs/ops/deploy.md#before-a-demo)).
3. Start the web app (`npm start` in `frontend/`) and open http://localhost:4200 in a **private
   window**, so no PayPal session of yours is used. Log in as a traveler (for example
   `demo.traveler.four` from the demo data) and open an upcoming paid travel.
4. Pay with PayPal: log in to PayPal's window with the **French sandbox buyer** account (PayPal
   developer dashboard, "Sandbox accounts"). Or pay by card with PayPal's test card
   `4012 8888 8888 1881`, any future expiry date, any CVV, any name. The name `CCREJECT-REFUSED`
   makes PayPal refuse the card.
5. My trips shows "Paid … with PayPal" or "with card". Cancel it: "Paid …, refunded".

**Cards refused with `UNPROCESSABLE_ENTITY`** (`payment`'s log shows PayPal answering 422): the
sandbox **business** account must be French and have "Expanded Credit and Debit Card Payments"
active. A new sandbox account and a new app fixed it for us.

More: the pay screen in [frontend/README.md](frontend/README.md#payments), the API in
[docs/payment-api.md](docs/payment-api.md).

### End-to-end journey (sign up, pay, cancel)

```bash
USER_ADMIN_PASSWORD=... ./scripts/e2e-journey.sh
```
One traveler's whole paid journey through the gateway of the **local** dev stack (any other
`API_BASE` is refused): sign up and log in, pick an upcoming paid travel more than 3 days away with
places left, `POST /api/payments` with `CARD`, approve the PayPal order, subscribe (201 `CONFIRMED`,
the travel's price paid, one place less), send the same request again (same booking, no second
booking, one capture at PayPal), cancel (`CANCELLED`, the place is free, PayPal shows the capture
`REFUNDED`), and last the admin deletes the test traveler, also after a failure. Each step prints OK
or FAIL; the exit code is 0 only if all pass.

- **Sandbox only.** Our app never sees a card number (PCI DSS): PayPal's form takes it in the
  browser. The script plays the browser: it approves the order with PayPal's public test card
  (`POST /v2/checkout/orders/{id}/confirm-payment-source`, always `api-m.sandbox.paypal.com`), with
  the sandbox keys it reads from `.env` and never prints. With the fake keys of `.env.example` it
  stops at once.
- If PayPal does not answer `APPROVED`, the script prints the approval link and waits (up to
  `E2E_APPROVAL_TIMEOUT`, 900 s) until you approve it by hand, then goes on: the run is then
  **semi-automatic** and the result line says so.
- It runs **by hand, not in Jenkins**: it needs the dev stack, PayPal's sandbox and real sandbox keys.

### Stop
```bash
docker compose -f compose.yaml -f compose.dev.yaml down
```
The dev Vault is in-memory, so stopping it wipes it. `dev-up.sh` seeds it again on every run.
PostgreSQL, Neo4j, Elasticsearch and RabbitMQ keep their data in Docker volumes. To start from empty
volumes, add `-v` to the command above.

### Tests
```bash
cd backend/<service> && ./mvnw test
```
Tests never register with or fetch from Eureka, so no running stack is needed.

### Java formatting
Before pushing Java changes, run `./mvnw spotless:apply` from each changed
`backend/<service>` directory. CI runs `spotless:check` during `mvn verify`
and fails if formatting is incorrect.

Known log warnings and why they're accepted: [docs/ops/known-warnings.md](docs/ops/known-warnings.md).

### Server setup (Ansible)
```bash
scripts/ansible.sh ansible-playbook site.yml --check --diff   # dry run
scripts/ansible.sh ansible-playbook site.yml --diff           # real run
```
Ansible runs in a pinned container, so it works from Windows too. Needs Docker and access to
the server's Tailscale network. How it works, how to run it and how to explain it:
[docs/ops/ansible.md](docs/ops/ansible.md).
Caddy, the HTTPS entry point (shared with other apps on the server; we own only our site file):
[docs/ops/caddy.md](docs/ops/caddy.md).
Deploy the app on the server (`deploy.yml`, live at https://travel.ayoubnachti.dev):
[docs/ops/deploy.md](docs/ops/deploy.md).

### Failover test (load + kill a replica)
```bash
scripts/failover-test.sh dev-kill-user "docker kill travel-plan-user-1"   # then: dc start user
```
k6 in a container, 60 s of load, kills the replica after 15 s, fails if any request failed.
Results in `loadtest/results/` (not committed). How failover works and the measured numbers:
[docs/ops/failover.md](docs/ops/failover.md). It proves failover under load.

### Load test (high traffic, every action under 5 s)
```bash
scripts/load-test.sh dev-load   # server: export the passwords, then K6_HOST=ubuntu@oci-demo BASE_URL=https://travel.ayoubnachti.dev scripts/load-test.sh <name>
```
k6 in a container: 50 users (travelers, managers, admins) plus 1 login per second, reads only,
4 min 30 s. Fails if any request fails or takes 5 s or more. On the server: 0 failed requests,
slowest request 318 ms. It is not a limit test. How to run it, the numbers and the limits:
[docs/ops/load-test.md](docs/ops/load-test.md).

## Contributing

- All work is tracked as issues `TP-<n>` (issue `#n` = `TP-n`).
- Branch per ticket from an up-to-date `main`: `feat/TP-<n>-<desc>` (also `fix/`, `docs/`, `chore/`, `test/`).
- PR titles follow `type(scope): TP-<n> description`. PRs need one approval and all conversations resolved; nobody pushes to `main` directly.

## Team

- Youssef Jaouhar ([@Jaouhar-Yossef](https://github.com/Jaouhar-Yossef))
- Ayoub Nachti ([@ayoubnachti](https://github.com/ayoubnachti))

## Documentation

The main docs start with an "Explain it in the audit" section. The runbooks in `docs/ops/` are
step-by-step guides; some have one too.

| Area | Doc |
|---|---|
| Architecture | [docs/architecture.md](docs/architecture.md) |
| Decisions | [docs/adr/README.md](docs/adr/README.md) (ADR index) |
| Data schemas (PostgreSQL, Neo4j) | [docs/schema.md](docs/schema.md) |
| Security | [docs/security.md](docs/security.md) |
| CI/CD | [docs/ci-cd.md](docs/ci-cd.md), server: [docs/ops/ci-server.md](docs/ops/ci-server.md) |
| Phase 2 (Let's Travel) | [contracts](docs/contracts.md) (endpoints, events, access and pages per role), [search](docs/search.md) |
| Libraries | [docs/libraries.md](docs/libraries.md) |
| Ansible and deploy | [docs/ops/ansible.md](docs/ops/ansible.md), [docs/ops/deploy.md](docs/ops/deploy.md) |
| Failover and load test | [docs/ops/failover.md](docs/ops/failover.md), [docs/ops/load-test.md](docs/ops/load-test.md) |
| Login and tokens | [docs/auth.md](docs/auth.md) |
| APIs | [users](docs/users-api.md), [bookings](docs/booking-api.md), [payments and payment methods](docs/payment-api.md) (no travel API page yet) |
| Events | [travel.deleted](docs/travel-events.md), [user.deleted](docs/user-events.md) |
| Runbooks | [caddy](docs/ops/caddy.md), [data stores](docs/ops/data-stores.md), [dev Vault](docs/ops/dev-vault.md), [server Vault](docs/ops/vault-server.md), [server baseline](docs/ops/server-baseline.md), [known warnings](docs/ops/known-warnings.md) |
| Observability (traces) | [docs/observability.md](docs/observability.md), [ADR-023](docs/adr/023-observability.md) |

### Audit questions

C1–C13 are the 13 "Comprehension" questions of the audit sheet, in order.

| | Question | Answered in |
|---|---|---|
| C1 | Boundaries defined by business domain? | [architecture.md](docs/architecture.md), answer 1 |
| C2 | Services aligned with business functions? | [architecture.md](docs/architecture.md), answer 2 |
| C3 | Services operate independently? | [architecture.md](docs/architecture.md), answer 3 |
| C4 | Deploy, update, scale one service without affecting others? | [architecture.md](docs/architecture.md), answer 4 (a deploy recreates every container: known limit) |
| C5 | Independent scalability? | [architecture.md](docs/architecture.md), answer 5 |
| C6 | Still working when services fail? | [architecture.md](docs/architecture.md), answer 6; [ops/failover.md](docs/ops/failover.md) |
| C7 | An API gateway? | [architecture.md](docs/architecture.md), answer 7 |
| C8 | Trace a request across services? | [observability.md](docs/observability.md): proofs A–C in dev, [server proof](docs/observability.md#server-proof-2026-12-19) of A and B (2026-12-19); summary: [architecture.md](docs/architecture.md), answer 8 |
| C9 | Explain an Ansible playbook | [ops/ansible.md](docs/ops/ansible.md); `deploy.yml` step by step: [ops/deploy.md](docs/ops/deploy.md) |
| C10 | Unit tests for each feature, run on every PR? | [ci-cd.md](docs/ci-cd.md), answer 2 |
| C11 | SonarQube free of errors or warnings that break CI? | [ci-cd.md](docs/ci-cd.md), answers 3 and 4 |
| C12 | TLS, secret management, least privilege? | [security.md](docs/security.md); SQL injection, XSS, hashed passwords, roles, TLS and privacy with a test and a command each: [Prove it in the audit](docs/security.md#prove-it-in-the-audit) (TP-110) |
| C13 | PostgreSQL and Neo4j schemas support the requirements? | [schema.md](docs/schema.md) |
