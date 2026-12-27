# Travel events (outbox → RabbitMQ)

How `travel` publishes saved and deleted travel changes (TP-17, TP-102, ADR-005). Booking's readers
are in [booking-api.md](booking-api.md): [`travel.deleted`](booking-api.md#the-traveldeleted-consumer)
and, since TP-103, [`travel.saved`](booking-api.md#the-travelsaved-reader). Table:
[schema.md](schema.md#travel_db-tp-20). RabbitMQ rights: [data-stores.md](ops/data-stores.md).

## Explain it in the audit

1. **The change and event are saved together.** Create, update, reassign, and republish write a
   `travel.saved` snapshot to `outbox_events` in the same transaction as the travel change.
   `DELETE /api/travels/{id}` similarly records `travel.deleted` with the delete. The database
   change and its outbox row commit together or both roll back. No RabbitMQ call happens in the
   request transaction.
2. **A relay sends the rows.** Every second, each `travel` replica claims up to 20 unsent rows for
   60 s (`FOR UPDATE SKIP LOCKED`): two replicas never take the same row at the same time. It
   publishes each one to the `travel.events` exchange and waits for RabbitMQ's confirm.
3. **A row is marked sent only after the broker confirms it.** No confirm, a nack, or a message
   returned because no queue is bound → the row stays unsent and is tried again when the claim
   expires. So an event can be sent twice, never lost. Booking handles each `eventId` once.
4. **The trace goes along.** The row keeps the request's W3C `traceparent`; the relay puts it on
   the message (ADR-023). Booking continues delete-event traces: its consumer span is a child of travel's HTTP server
   span, in the same trace, and its log line carries the same `trace.id` (TP-32,
   [observability.md](observability.md)).
5. **RabbitMQ down doesn't stop travel.** RabbitMQ is left out of travel's (and booking's) health
   check on purpose: otherwise Eureka and the gateway would drop both replicas and every travel route
   would answer 503 (seen in dev before the fix). Travel changes keep working; events wait in the outbox.
6. **Least privilege:** `travel_svc` can declare and publish to `travel.events`, nothing else, and
   reads no queue.

## `travel.deleted` contract

| | Value |
|---|---|
| Exchange | `travel.events`: topic, durable, not auto-delete, no arguments. Declared by `travel` and `booking` with the same arguments, so either can start first (different arguments → `PRECONDITION_FAILED`). |
| Routing key | `travel.deleted` |
| Body (JSON) | `{"eventId":"<uuid>","travelId":"<uuid>","occurredAt":"<ISO-8601>"}` |
| Properties | `message_id` = `eventId`, `content_type` = `application/json`, persistent; header `traceparent` (W3C) when emitted by a request |

Fields can be added later; never rename or remove one (booking ignores unknown fields).

## How it is built

| Piece | Where | What it does |
|---|---|---|
| `outbox_events` | Flyway V2 + V3 | one row per event; `published_at` null = not sent yet; `claimed_by` + `locked_until` = the claim |
| `OutboxEventService` | `messaging/outbox` | builds event bodies (Jackson 3 `JsonMapper`) and the `traceparent` (tracer's own propagator), saves the row; called by travel create/update/reassign/republish/delete inside their transactions |
| `OutboxEventClaimRepositoryImpl` | `messaging/outbox` | the claim: one `UPDATE … FROM (SELECT … FOR UPDATE SKIP LOCKED LIMIT 20) RETURNING id` |
| `OutboxEventRelay` | `messaging/outbox` | `@Scheduled` every 1 s (`travelplan.outbox.relay.fixed-delay`); publishes, waits up to 5 s for the confirm, then marks the row (only if this replica still holds the claim) |
| `RabbitConfig` | `messaging` | declares `travel.events` |
| `application.yml` | `spring.rabbitmq.*` | host `rabbitmq`, vhost `travel-plan`, correlated publisher confirms, returns, `template.mandatory` |
| `application.yml` | `management.health.rabbit.enabled: false` | RabbitMQ not in `/actuator/health` (travel and booking), so a broker outage doesn't remove the replicas from Eureka / the gateway |

## `travel.saved` (L4)

The event is a complete travel snapshot. It is recorded after each create, update, manager
reassignment, and admin republish. It contains no database IDs for child entries, so readers replace
their stored lists from the snapshot.

```json
{
  "eventId": "<uuid>",
  "occurredAt": "<ISO-8601>",
  "travelId": "<uuid>",
  "version": 3,
  "title": "Desert week",
  "description": "Seven days around Merzouga.",
  "startDate": "2027-01-10",
  "endDate": "2027-01-16",
  "durationDays": 7,
  "capacity": 12,
  "price": 499.00,
  "managerId": "<uuid>",
  "destinations": [{ "name": "Merzouga" }],
  "activities": [{ "type": "Hiking", "name": "Dune walk" }],
  "accommodations": [{ "type": "Camp", "name": "Erg Chebbi camp" }],
  "transports": [{ "type": "Bus", "name": "Coach from Fes" }]
}
```

`description` can be `null`; all four child lists are present, including when empty. The routing
key and body follow [contracts.md](contracts.md#travel-saved-from-travel-l4). The durable
`booking.travel-saved` queue is declared and bound by booking, and booking reads it (TP-103,
`TravelSavedListener`): it keeps booking's travel copy in step for My trips, with the version rule
and "deleted wins" ([booking-api.md](booking-api.md#the-travelsaved-reader)). The events sent in L4,
before the reader existed, waited in the queue and are read when it starts. `booking_svc` has the
configure, read, and write permissions needed to declare, bind and read this queue.

`OutboxEventService.recordTravelSaved` serializes the snapshot, event ID, event type and request
trace context into the same outbox table used for deletes. The existing relay publishes it to
`travel.events` with persistent delivery, `message_id = eventId`, JSON content type, and the saved
event's routing key. A broker outage leaves the row pending; a failed DB transaction cannot publish
an event. Repeated republish creates new event IDs with the same travel version, allowing a reader
to repair its copy.

The `travel.saved` body and outbox rollback behavior are covered by
`OutboxEventServiceTest` and `TravelServiceIntegrationTest`; queue declaration and binding are
covered by `RabbitConfigTest`.

Tracing: Micrometer Tracing on OpenTelemetry, sampling 1.0, spans exported to Tempo over OTLP
(TP-32, [observability.md](observability.md)). The relay's scheduled runs are not traced. Tests turn
the relay off with `travelplan.outbox.relay.enabled=false`.

## Proof

Tests (every `mvn verify`):

- `TravelServiceTest`: the outbox row is written before the delete; no row for an unknown travel.
- `TravelPersistenceIntegrationTest` (PostgreSQL in Testcontainers): after a delete, one unsent
  `travel.deleted` row exists; a claimed row can't be claimed by a second worker, and can be once
  the claim expires.
- `OutboxEventServiceTest`: the body has exactly `eventId`, `travelId`, `occurredAt` (text); the
  stored `traceparent` is the propagator's.
- `OutboxEventRelayTest`: ack → marked sent, with `message_id`, JSON type and `traceparent`; nack
  or returned → not marked.

End to end on the dev stack (2026-12-15, branch `feat/TP-17-outbox-rabbitmq`):

- **Postman** "Travel-Plan API", environment "Travel-Plan dev": 65 tests, 0 failures. The last check
  ("cascade: the deleted travel has no bookings left") waits 3 s after the travel delete and expects
  the travel's bookings list to be empty.
- **Outbox rows** (`travel_db.outbox_events`): two `travel.deleted` rows, `published_at` set,
  `claimed_by` empty, `traceparent` = `00-<trace id>-<span id>-03` (W3C; flags `03` = sampled +
  random trace id, Trace Context level 2).
- **Booking** handled each event about 70 ms after `published_at`, the event id equal to the outbox
  row id:

```
booking-1 … TravelDeletedListener : travel.deleted 6419b9fb-…: travel eddfffe9-… gone, 1 booking(s) deleted
booking-2 … TravelDeletedListener : travel.deleted 21c89f6b-…: travel 5c3603b6-… gone, 0 booking(s) deleted
```

- `travel` logs in as `travel_svc` on `rabbitmq:5672/travel-plan`; `travel_svc` rights on the vhost:
  `^travel\.events$  ^travel\.events$  ^$`.
- **RabbitMQ stopped, before the health fix:** `GET /api/travels/{id}` → 503 (both travel replicas
  reported DOWN because of the RabbitMQ health check).
- **RabbitMQ stopped, after the fix** (`dc stop rabbitmq`): `GET /api/travels/{id}` still answered by
  travel; Postman 64/65, the only failure the cascade check (expected); the travel delete → 204. The
  two new rows waited with `published_at` empty, each claimed by one replica, whose relay logged
  `UnknownHostException: rabbitmq` and retried when its 60 s claim expired. `dc start rabbitmq` at
  20:29:06 → rows published at 20:29:24 and 20:29:27 (**18 s and 21 s**), booking handled each
  ~30–50 ms later; nothing lost, nothing sent twice:

```
booking-1 … travel.deleted 9667126a-…: travel 0a106db6-… gone, 1 booking(s) deleted   (20:29:24.216)
booking-2 … travel.deleted 313fdcd2-…: travel ddcd064e-… gone, 0 booking(s) deleted   (20:29:27.195)
```

## Known limits

- **Up to ~1 s delay** between the delete and the event (relay interval), plus booking's handling.
- **A broker that hangs** (no confirm) costs 5 s per row; a batch of 20 can outlast the 60 s claim,
  and another replica may send the same row again. Booking's dedupe makes that harmless.
- **While RabbitMQ is down**, each waiting row logs one ERROR with a stack trace per retry (about
  once a minute per row). Noisy, but it is the signal that events are waiting.
- **Recovery takes up to ~60 s** after RabbitMQ is back (the claim of a failed row has to expire
  first; 18–21 s in the dev test).
- **Sent rows stay** in `outbox_events` (`published_at` set). No clean-up job yet; the table grows
  by one small row per deleted travel.
- **The relay's own log lines have no trace id** (its scheduled runs are not traced, TP-32). The
  event still carries the request's `traceparent`, which starts at the gateway.
