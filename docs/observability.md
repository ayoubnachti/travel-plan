# Observability (traces and logs)

How one request is followed across the services and through RabbitMQ (TP-32, audit line C8).
Decision: [ADR-023](adr/023-observability.md) (replaces ADR-012). Events: [travel-events.md](travel-events.md),
[user-events.md](user-events.md). Server side: [deploy.md](ops/deploy.md).

## Explain it in the audit

1. **Every service sends its spans to Tempo** (OpenTelemetry, OTLP/HTTP, sampling 1.0: every
   request is kept). The gateway starts the trace, or continues the caller's `traceparent`, and
   passes the W3C `traceparent` to the service it calls.
2. **The trace survives RabbitMQ.** `travel` (and `user`) save the request's `traceparent` in the
   outbox row, in the same transaction as the delete. The relay puts it on the message, and booking
   continues it: booking's `rabbitmq.consume` span is a **child** of travel's (or user's) HTTP server
   span, in the **same trace**. A message that fails shows one error span per attempt.
3. **Logs and traces point to each other.** Every service logs ECS JSON on stdout. A line written
   inside a request or inside the consumer carries `trace.id` and `span.id`, so you can go from a log
   line to its trace and back.
4. **Only real traffic is traced.** Health checks (`/actuator/**`), Eureka (`/eureka/**`), the
   relay's scheduled runs and the Spring Security steps are left out. An idle stack sends no traces
   (measured: 0 in 6 minutes).
5. **Tempo and Grafana are not public.** Tempo keeps 7 days of traces on a Docker volume. Grafana has
   only a Tempo datasource. On the server neither publishes a port: Grafana is reached by an SSH
   tunnel, and its admin password is in Vault.
6. **Not traced:** database calls (no JDBC spans, a phase 2 idea in ADR-023).

## Start the stack

```bash
./scripts/dev-up.sh
```

Grafana: http://127.0.0.1:3000, user `admin`, password `GRAFANA_ADMIN_PASSWORD` in `.env`. Tempo has no
port, even in dev: query it as below.

## Query Tempo without a port

A throwaway container on the `obs` network calls Tempo's HTTP API:

```bash
tempo() { MSYS_NO_PATHCONV=1 docker run --rm --network travel-plan_obs alpine:3.22 wget -qO- "http://tempo:3200$1"; }
tempo /api/v2/traces/<trace id>                               # one trace (JSON)
tempo "/api/search?tags=service.name%3Dbooking&limit=20"      # recent traces of a service
```

Search results give trace ids **without leading zeros**: pad them to 32 hex characters before
fetching the trace. On the server, run the same `docker run` over SSH (`ssh ubuntu@oci-demo "docker run ..."`).

## Know the trace id

The gateway returns no trace header and logs nothing on a successful request. To know the trace id in
advance, send your own `traceparent`; the gateway continues it:

```bash
TRACE=$(openssl rand -hex 16)
TP="00-$TRACE-$(openssl rand -hex 8)-01"
```

In Tempo the gateway's root span then has a parent that is not in the trace: your curl, which sends no
span. That is expected. Without your own `traceparent`, take the `trace.id` from booking's log line
(proofs B and C) or search Tempo.

## Proof A: gateway → service

```bash
TOKEN=<accessToken from POST /api/auth/login, README "Log in">
curl -s -o /dev/null -w '%{http_code}\n' -H "Authorization: Bearer $TOKEN" -H "traceparent: $TP" \
  "http://127.0.0.1:8080/api/users?size=1"
sleep 6                     # services send spans in batches every few seconds
tempo /api/v2/traces/$TRACE
```

Result (dev, 2026-12-18, branch `feat/TP-32-observability` at `0612838`): 200, trace
`82576a4ae0783285d15dd954e57556a4`.

| Service | Kind | Span | Span id | Parent |
|---|---|---|---|---|
| gateway | SERVER | `http get` | `5f5b2f61efbe1f91` | the curl's `traceparent` |
| gateway | CLIENT | `HTTP GET` | `d0a406aecdcad54b` | `5f5b2f61efbe1f91` |
| user | SERVER | `http get /api/users` | `58c550419f11b2bf` | `d0a406aecdcad54b` |

The user service read the list from PostgreSQL, but database calls have no span (ADR-023).

**Screenshot:** _to add_ (Grafana → Explore → Tempo → trace `82576a4a…`).

## Proof B: travel delete → RabbitMQ → booking

Create a travel with a booking (ADMIN token, bodies from [users-api.md](users-api.md),
[booking-api.md](booking-api.md)), then delete the travel with your `traceparent`:

```bash
H=(-H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json')
idof() { sed -n 's/^{"id":"\([^"]*\)".*/\1/p'; }
MANAGER=$(curl -s "${H[@]}" -X POST http://127.0.0.1:8080/api/users -d '{"username":"proof-mgr","email":"proof-mgr@example.test","fullName":"Proof Manager","password":"Proof-pass-123","role":"TRAVEL_MANAGER"}' | idof)
TRAVELER=$(curl -s "${H[@]}" -X POST http://127.0.0.1:8080/api/users -d '{"username":"proof-trv","email":"proof-trv@example.test","fullName":"Proof Traveler","password":"Proof-pass-123","role":"TRAVELER"}' | idof)
TRAVEL=$(curl -s "${H[@]}" -X POST http://127.0.0.1:8080/api/travels -d "{\"title\":\"Proof travel\",\"startDate\":\"2027-06-01\",\"endDate\":\"2027-06-05\",\"capacity\":5,\"managerId\":\"$MANAGER\",\"destinations\":[{\"name\":\"Rabat\"}]}" | idof)
curl -s "${H[@]}" -X POST http://127.0.0.1:8080/api/bookings -d "{\"travelId\":\"$TRAVEL\",\"userId\":\"$TRAVELER\"}"

curl -s -o /dev/null -w '%{http_code}\n' -X DELETE "${H[@]}" -H "traceparent: $TP" http://127.0.0.1:8080/api/travels/$TRAVEL
docker exec travel-plan-postgres-1 psql -U postgres -d booking_db -tAc "select count(*) from bookings where travel_id='$TRAVEL'"   # 0
docker logs travel-plan-booking-1 2>&1 | grep $TRACE; docker logs travel-plan-booking-2 2>&1 | grep $TRACE
sleep 6                     # without it, a span still waiting in its batch is missing from the trace
tempo /api/v2/traces/$TRACE
```

Result (same run): 204, booking removed, trace `ba942a459a9ceaffc748780f5f33fdb2`. The outbox row
stored `00-ba942a459a9ceaffc748780f5f33fdb2-70123b19c74116c4-01`: travel's server span.

| Service | Kind | Span | Span id | Parent |
|---|---|---|---|---|
| gateway | SERVER | `http delete` | `24dfc9eb1a83e391` | the curl's `traceparent` |
| gateway | CLIENT | `HTTP DELETE` | `9c1f8cbec4be9717` | `24dfc9eb1a83e391` |
| travel | SERVER | `http delete /api/travels/{id}` | `70123b19c74116c4` | `9c1f8cbec4be9717` |
| booking | CONSUMER | `rabbitmq.consume` | `f88f9957410d7365` | **`70123b19c74116c4`** (travel's server span) |

Booking's log line: `trace.id=ba942a459a9ceaffc748780f5f33fdb2`, `span.id=f88f9957410d7365`,
`travel.deleted …: travel d5d31a8e-… gone, 1 booking(s) deleted`.

**Screenshot:** _to add_ (Grafana → Explore → Tempo → trace `ba942a45…`).

## Proof C: user delete → RabbitMQ → booking

Same as proof B with `DELETE /api/users/{traveler id}` on a traveler who has a booking. Result (same
run): 204, the traveler's booking removed, trace `bb7077359703567154cf5f88e8618a76`.

| Service | Kind | Span | Span id | Parent |
|---|---|---|---|---|
| gateway | SERVER | `http delete` | `a3504df0a64e28fb` | the curl's `traceparent` |
| gateway | CLIENT | `HTTP DELETE` | `655f8a9afccc1f5d` | `a3504df0a64e28fb` |
| user | SERVER | `http delete /api/users/{id}` | `c4cfbc8171508fd1` | `655f8a9afccc1f5d` |
| booking | CONSUMER | `rabbitmq.consume` | `d45f07b6711f885b` | **`c4cfbc8171508fd1`** (user's server span) |

Booking's log line: `trace.id=bb7077359703567154cf5f88e8618a76`, `span.id=d45f07b6711f885b`.

**Screenshot:** _to add_ (Grafana → Explore → Tempo → trace `bb707735…`).

## Server proof (2026-12-19)

Proofs A and B on the server: `https://travel.ayoubnachti.dev`, `main` at `f6e2e88` (deployed by
Jenkins build #30). Same steps as in dev, with the public URL instead of `127.0.0.1:8080` and our own
`traceparent`. Tempo was queried over SSH (`docker run` on `travel-plan_obs`, see "Query Tempo
without a port"). Every span has `deployment.environment=prod`.

### Proof A on the server: gateway → service

12:26 UTC, `GET /api/users?size=1` with `traceparent`
`00-a96704c3e6683a2df9ee736fc0a15edc-76133a0f4eb5b9b4-01`. Result: 200, trace
`a96704c3e6683a2df9ee736fc0a15edc`, 3 spans.

| Service | Kind | Span | Span id | Parent |
|---|---|---|---|---|
| gateway | SERVER | `http get` | `65fca0b9f4debcab` | the curl's `traceparent` (`76133a0f4eb5b9b4`) |
| gateway | CLIENT | `HTTP GET` | `11f3025a72627141` | `65fca0b9f4debcab` |
| user | SERVER | `http get /api/users` | `1eba88411eb82d37` | `11f3025a72627141` |

**Screenshot:** _to add_ (Grafana → Explore → Tempo → trace `a96704c3…`).

### Proof B on the server: travel delete → RabbitMQ → booking

12:19 UTC, with `traceparent` `00-88e1bad83897b8fa2d89dba395d408a4-0222d9c71d3ad68b-01`. The proof
users and travel were deleted afterwards.

Result: 204, the travel's booking removed (0 left), trace `88e1bad83897b8fa2d89dba395d408a4`, 4 spans.
The outbox row stored
`00-88e1bad83897b8fa2d89dba395d408a4-44472e38cb0355ba-01`: travel's server span.

| Service | Kind | Span | Span id | Parent |
|---|---|---|---|---|
| gateway | SERVER | `http delete` | `22ce9df0bdcb5e1a` | the curl's `traceparent` (`0222d9c71d3ad68b`, checked against the header sent) |
| gateway | CLIENT | `HTTP DELETE` | `bbaa67ce854ac017` | `22ce9df0bdcb5e1a` |
| travel | SERVER | `http delete /api/travels/{id}` | `44472e38cb0355ba` | `bbaa67ce854ac017` |
| booking | CONSUMER | `rabbitmq.consume` | `c355afc7d5c3d6bf` | **`44472e38cb0355ba`** (travel's server span) |

Booking's consumer span starts 0.84 s after travel's server span. Booking's log line:
`trace.id=88e1bad83897b8fa2d89dba395d408a4`, `span.id=c355afc7d5c3d6bf`,
`travel.deleted b012d928-…: travel fa96c160-… gone, 1 booking(s) deleted`.

**Screenshot:** _to add_ (Grafana → Explore → Tempo → trace `88e1bad8…`).

## A message that fails

A `travel.deleted` without `travelId`, published by hand with a `traceparent` (dev, 2026-12-18): trace
`2e9ca531e1d60994cf08caac6de693b4` has **4** `rabbitmq.consume` spans (1 try + 3 retries), each with
status ERROR and an `exception` event (`IllegalArgumentException: travel.deleted without eventId or
travelId`), all children of the header's span. Then the message went to `booking.travel-deleted.dlq`
(removed afterwards).

## Grafana (SSH tunnel)

Dev: http://127.0.0.1:3000. On the server Grafana publishes no port (same as the RabbitMQ UI,
[deploy.md](ops/deploy.md)). Tunnel to the container address on the `obs` network:

```bash
ssh ubuntu@oci-demo "docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}} {{end}}' travel-plan-grafana-1"
MSYS_NO_PATHCONV=1 ssh -N -L 3000:<address>:3000 ubuntu@oci-demo     # then http://127.0.0.1:3000, user admin
```

The address changes when the container is recreated: look it up again after a deploy. The `admin`
password is in Vault at `secret/infra/grafana` (read it inside the Vault container with the root token).
In Grafana: Explore → Tempo → paste the trace id.

## Known limits

- **The `obs` network is not `internal`.** Tempo and Grafana could reach the internet (Grafana's usage
  reporting and update checks are off). Making it internal is not done: the SSH tunnel to a container
  on an internal network is not verified.
- **No database spans.** JDBC calls are not instrumented (ADR-023, phase 2 idea).
- **Calls between services are not traced yet.** Booking (to travel and user), travel (to user) and
  user (to travel) build their HTTP client with `RestClient.builder()` instead of Spring Boot's
  builder, so the call has no span and sends no `traceparent`: the called service starts a new trace
  (seen in dev: a root `http get /api/travels/{id}` in travel for each booking created). The proofs
  above don't use these calls.
- **Spring Security observations are off.** The predicate that drops `/actuator/**` and `/eureka/**`
  runs before an observation has a parent, so the security spans inside a dropped health check became
  orphan root traces (532 in 5 minutes when measured). Real traces lose the security steps
  (authentication, authorization), not the service hops.
- **The "Retries exhausted" log line has no `trace.id`.** Spring AMQP's recoverer runs after the
  consumer span's scope is closed. The error spans still show every attempt.
- **The relay's own log lines have no `trace.id`** (its scheduled runs are not traced). The event
  still carries the request's `traceparent`.
- **Dev reads the Grafana password from `.secrets/grafana_admin_password`**, which `dev-up.sh` writes
  from `GRAFANA_ADMIN_PASSWORD` in `.env`. The dev Vault gets a copy (`secret/infra/grafana`) that
  nothing reads. Only the server reads it from Vault: Ansible writes it to the root-only secrets
  folder, mode `0400`, owned by uid 472.
- **Linux dev machines (not verified):** `dev-up.sh` writes the secret file with mode `0600`, owned by
  you. Grafana runs as uid 472 and Compose mounts the file with its host permissions, so on Linux Grafana
  probably can't read it. Docker Desktop (Windows, macOS) doesn't enforce this. If Grafana fails to start
  on Linux, `chmod 0644 .secrets/grafana_admin_password` (dev value only).
- **A change to `tempo/tempo.yaml` or `grafana/provisioning/` needs a container restart**: they are
  mounted files, so Compose doesn't see the change ([deploy.md](ops/deploy.md)).
