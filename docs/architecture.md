# Architecture

Travel-Plan is a web application on top of Spring Boot microservices. One API gateway is the
entry point for the API, Eureka is the registry, each business service owns a PostgreSQL
database, and RabbitMQ carries delete events between services. Everything runs with Docker
Compose on one OCI server, deployed by Ansible. The decisions behind it are in the
[ADRs](adr/README.md). This page is the overview and links to the details.

## Explain it in the audit

1. **How are the service boundaries chosen?** By business domain. `user`: accounts, roles,
   login. `travel`: travel offers and their details. `booking`: which traveler joins which travel,
   and places left. `payment`: payment methods, and payments through PayPal (create the order,
   take the money, give it back). `gateway` and `discovery` are infrastructure. A
   traveler is a user with the `TRAVELER` role plus their bookings, so there is no separate
   traveler service (ADR-002).
2. **Does each service match one business function?** Yes. Each admin area has one owning
   service: users → `user`, travels → `travel`, travelers → `booking`, payment methods →
   `payment`. The travelers screen also reads users and travels, to pick them. The table below
   lists what each service owns.
3. **Do the services work independently?** Each one has its own Maven project, image and
   database, and never reads another service's database. They talk through HTTP calls or events.
   The direct calls are the limit: adding a traveler needs `travel` and `user` up (`booking`
   answers 503 if not), deleting a manager needs `travel` up, and deleting a travel needs `booking`
   up (`travel` answers 503 if not). Paying (TP-105) needs `payment` and PayPal: creating a
   payment needs `travel` too (503 if not); a paid subscription without an answer from `payment`
   is kept as `PENDING` (202) and finished later; a cancel of a paid booking answers 503 and changes
   nothing until the refund goes through.
4. **Can one service be deployed, updated or scaled alone?** In design, yes: one image and one
   Compose service each. In practice, not yet: a deploy of a new commit recreates every Spring
   container at once, which gives about 2 minutes of errors ([ops/failover.md](ops/failover.md),
   "Known limits"). There is no rolling update.
5. **Can each service scale on its own?** The services keep their data in PostgreSQL, and both
   `user` replicas sign tokens with the same key from Vault, so any replica can answer any request.
   Every replica registers in Eureka, so adding replicas needs no routing change. But the replica count is two
   variables: `gateway_replicas` and `app_service_replicas`, shared by the four business services
   ([ops/deploy.md](ops/deploy.md)). A count per service is not built.
6. **Does the system keep working when a service fails?** Every service runs two replicas. The
   gateway checks each replica's health every second and retries `GET` on another replica.
   Measured: one `user` replica killed under load, 33,505 requests, 0 errors. With both `payment`
   replicas stopped, only payment routes fail, with a 503 (measured before TP-105; since then a paid
   subscription is also kept `PENDING`, and a paid cancel answers 503). If RabbitMQ is down, deletes still work
   and the events wait in the outbox. PostgreSQL, Neo4j, RabbitMQ, Caddy and the server itself
   have one instance each ([ops/failover.md](ops/failover.md), ADR-003).
7. **Is there an API gateway?** Yes, Spring Cloud Gateway, two replicas behind Caddy. It routes
   `/api/<resource>/**` to the service, checks the JWT (each service checks the role), retries reads, and
   adds `X-Instance-Id` to every answer (ADR-003, ADR-013, ADR-020).
8. **Can you trace a request across services?** Yes. Every service sends its spans to Tempo
   (OpenTelemetry, every request kept). The gateway starts the trace and passes the W3C
   `traceparent` to the service it calls. A delete keeps its trace through RabbitMQ: `travel` or
   `user` saves the `traceparent` in the outbox row, the relay puts it on the message, and
   `booking`'s consumer span is a child of the producer's HTTP span, in the same trace. Proven in
   dev on 2026-12-18 for gateway → `user`, and for a `travel` and a `user` delete through RabbitMQ
   to `booking`; proven on the server on 2026-12-19 for gateway → `user` and the `travel` delete
   ([observability.md](observability.md#server-proof-2026-12-19)). Grafana shows the traces; on the
   server it is reached by an SSH tunnel. Not traced: direct HTTP calls between services (the called
   service starts a new trace) and database calls ([observability.md](observability.md),
   [ADR-023](adr/023-observability.md)).

## Diagram

```mermaid
flowchart LR
    B[Browser] -- HTTPS --> C[Caddy<br/>shared, Let's Encrypt]
    C -- "/api/*" --> G[gateway ×2]
    C -- other paths --> W[web<br/>Angular files]
    G -. finds replicas .-> E[discovery ×2<br/>Eureka]
    G --> U[user ×2]
    G --> T[travel ×2]
    G --> BK[booking ×2]
    G --> P[payment ×2]
    BK -- HTTP --> T
    BK -- HTTP --> U
    BK -- "HTTP: capture, refund" --> P
    P -- HTTP --> T
    P -- "HTTPS (internet)" --> PP[PayPal sandbox]
    U -- HTTP --> T
    T -- HTTP --> U
    U -- user.deleted --> R[(RabbitMQ)]
    T -- travel.saved / travel.deleted --> R
    R --> BK
    U & T & BK & P --> PG[(PostgreSQL<br/>one database per service)]
    N[(Neo4j<br/>no data in phase 1)]
    CT[catalog ×2<br/>phase 2] --> ES[(Elasticsearch)]
    CT --> N
    V[Vault] -. secrets at start .-> U & T & BK & P & CT
    subgraph obs ["obs network, no published port"]
        TE[(Tempo<br/>traces, 7 days)]
        GF[Grafana<br/>SSH tunnel only]
    end
    G & U & T & BK & P -. spans .-> TE
    GF --> TE
```

Every Spring service also registers in Eureka (not drawn). One trace follows a delete from the
gateway to `travel` (or `user`), through RabbitMQ (the outbox row carries the `traceparent`), to
`booking` ([observability.md](observability.md)). Networks: which container can reach
which is in the ADR-017 amendments. Neo4j runs with its schema but no service uses it yet
([schema.md](schema.md), ADR-008).

Phase 2 (TP-101): `catalog` runs two replicas on `app`, `data` and `obs`, with logins for
Elasticsearch, Neo4j and RabbitMQ from Vault. Elasticsearch is one node on `data` only, security
on, no TLS ([ops/data-stores.md](ops/data-stores.md)). The gateway routes `/api/search/**` to
`catalog`. Since TP-104 (L6) it reads `travel.saved` and `travel.deleted` and serves search and
autocomplete ([search.md](search.md)). Recommendations come in L9. It does not depend on
either store's health: with Elasticsearch stopped, both replicas stay healthy.

## Services

| Service | Owns | Database | Calls | Events |
|---|---|---|---|---|
| `gateway` | Routing, token and role check, retries, replica health check | none | every business service | |
| `discovery` | Eureka registry, two peers (`discovery`, `discovery-2`) | none | | |
| `user` | Users, roles, passwords, tokens, the JWKS key | `user_db` | `travel`: does a manager still have travels? | publishes `user.deleted` |
| `travel` | Travels with destinations, activities, accommodations, transports, price, and manager ownership | `travel_db` | `user`: is the manager a `TRAVEL_MANAGER`? `booking`: does the travel still have active bookings (before a delete)? | publishes `travel.saved`, `travel.deleted` |
| `booking` | Travelers on a travel, places taken, a copy of each travel for My trips | `booking_db` | `travel` (capacity, dates), `user` (is it a `TRAVELER`?), `payment` (capture when subscribing to a paid travel, refund when cancelling one) | consumes `travel.saved`, `travel.deleted`, `user.deleted` |
| `payment` | Payment methods; payments through PayPal (`PAYPAL` and `CARD`, TP-105) | `payment_db` | `travel` (price, start date); PayPal's REST API over HTTPS: the only business service that calls the internet | |
| `catalog` | Search and autocomplete (Elasticsearch, L6, [search.md](search.md)); recommendations (Neo4j) come in L9 | none (Elasticsearch, Neo4j) | | consumes `travel.saved`, `travel.deleted` (L6); `user.events`, `booking.events` come in L9 |
| `web` | The built admin dashboard, served by a small Caddy container | none | | |

Gateway routes, from `backend/gateway/src/main/resources/application.yml`:

| Path | Service |
|---|---|
| `/api/users/**`, `/api/auth/**` | `user` |
| `/api/travels/**` | `travel` |
| `/api/bookings/**` | `booking` |
| `/api/feedback/**` (L8), `/api/reports/**` (L8), `/api/stats/**` (L8, L10) | `booking` (routes added in TP-101, endpoints in those tickets) |
| `/api/search/**` (L6), `/api/recommendations/**` (L9) | `catalog` (routes added in TP-101, endpoints in those tickets) |
| `/api/payment-methods/**`, `/api/payments/**` | `payment` (`/api/payments`: the pay screen's config and creating a payment, TP-105) |

API details: [auth.md](auth.md), [users-api.md](users-api.md), [travel-api.md](travel-api.md),
[booking-api.md](booking-api.md), [payment-api.md](payment-api.md). Tables:
[schema.md](schema.md).

## One request, step by step

`GET /api/travels/{id}` from the dashboard, on the server:

1. The browser calls `https://travel.ayoubnachti.dev/api/travels/{id}` with the access token in
   memory ([auth.md](auth.md)).
2. Caddy ends TLS and sends `/api/*` to one of the two gateways, skipping one that fails
   ([ops/caddy.md](ops/caddy.md)).
3. The gateway checks the token's signature with `user`'s public key (JWKS, cached). No valid
   token: 401.
4. The gateway's load balancer picks a `travel` replica that Eureka lists and that passed its last
   health check. The path is not changed (ADR-020).
5. `travel` checks the token again and the role (403 if not allowed), reads `travel_db`, and answers.
6. The gateway adds `X-Instance-Id` (the replica that answered) and sends the answer back. If the
   connection to the replica failed, it retries the `GET` on another one first.

A delete that crosses services, `DELETE /api/travels/{id}`: `travel` deletes the travel and
writes a `travel.deleted` row in its outbox in the same transaction. A relay sends it to RabbitMQ,
and `booking` deletes that travel's bookings ([travel-events.md](travel-events.md),
[user-events.md](user-events.md), ADR-005).

## Failover and load test

How failover works, the settings and the measured numbers: [ops/failover.md](ops/failover.md).
The load test is `loadtest/failover.js`: k6, 60 s of load, one container killed during the run,
and it fails if any request failed. It is a failover test only. There is no throughput or
capacity test, so we claim no requests-per-second figure.

## Dev and server

| | Dev (`scripts/dev-up.sh`) | Server (Ansible, [ops/deploy.md](ops/deploy.md)) |
|---|---|---|
| Entry point | Gateway on `127.0.0.1:8080` | Caddy, `https://travel.ayoubnachti.dev` |
| Dashboard | `npm start` in `frontend/`, proxies `/api` to the gateway | `web` container behind Caddy |
| Vault | Dev mode, in memory, fake values ([ops/dev-vault.md](ops/dev-vault.md)) | Server mode, TLS, manual unseal ([ops/vault-server.md](ops/vault-server.md)) |
| Compose file | `compose.yaml` + `compose.dev.yaml` | Template in the Ansible `app` role |

## More

- Decisions: [ADR index](adr/README.md). Service boundaries: ADR-002. Replicas and failover:
  ADR-003. Events: ADR-005. Networks and hardening: ADR-017. Images and Compose: ADR-021.
- Security: [security.md](security.md). CI/CD: [ci-cd.md](ci-cd.md). Ansible:
  [ops/ansible.md](ops/ansible.md). Traces: [observability.md](observability.md), ADR-023.
