# User events (outbox → RabbitMQ)

How `user` tells booking that a user was deleted, so booking cancels their upcoming bookings,
frees those places and removes the user from all their bookings (TP-16 part 2b, TP-103, ADR-005,
ADR-015). The outbox and relay are a copy of `travel`'s: how
they work, the claim and the retries are in [travel-events.md](travel-events.md). The consumer is
in [booking-api.md](booking-api.md#the-userdeleted-consumer). RabbitMQ rights:
[data-stores.md](ops/data-stores.md).

## Explain it in the audit

1. **The delete and the event are saved together.** `DELETE /api/users/{id}` first runs its checks
   (own account, last ADMIN, manager with travels: 409; travel down: 503). `DELETE /api/users/me`
   (TP-110) runs the same checks, except "own account", and the same two steps below. Then, in one transaction,
   it writes a `user.deleted` row in `user_db.outbox_events` and deletes the user (its refresh
   tokens go with it, `ON DELETE CASCADE`). Both are committed, or neither. A refused delete writes
   no event.
2. **Every deleted user sends the event**, whatever the role. Booking simply finds no bookings for
   an admin or a manager.
3. **The relay is travel's:** each `user` replica claims up to 20 unsent rows for 60 s
   (`FOR UPDATE SKIP LOCKED`), publishes them to `user.events`, and marks a row sent only after
   RabbitMQ confirms it and didn't return it. An event can be sent twice, never lost.
4. **Booking keeps the bookings and frees the places under the same lock as a new booking**
   (TP-103). For each travel the user has an active booking on, in travel id order, it locks that
   travel's `travel_seats` row. If the travel starts today or later, or booking has no copy of it,
   the booking is cancelled without a refund and the place comes back (`booked - 1`), only if a row
   really changed. A travel that already started keeps its `CONFIRMED` booking. At the end every
   booking of the user, cancelled ones included, gets `user_id = null`: nothing is deleted, because
   trips, ratings and income need the history. The fixed order means two consumers sharing travels
   can't deadlock; each event id is handled once (`processed_events`).
5. **RabbitMQ down doesn't stop `user`.** RabbitMQ is not part of user's health (same reason as
   travel: otherwise every user route, login included, would answer 503). Deletes keep working;
   events wait in the outbox.
6. **Least privilege:** `user_svc` can declare and publish to `user.events`, nothing else, and
   reads no queue.

## The contract

| | Value |
|---|---|
| Exchange | `user.events`: topic, durable, not auto-delete, no arguments. Declared by `user` and `booking` with the same arguments, so either can start first. |
| Routing key | `user.deleted` |
| Body (JSON) | `{"eventId":"<uuid>","userId":"<uuid>","occurredAt":"<ISO-8601>"}` |
| Properties | `message_id` = `eventId`, `content_type` = `application/json`, persistent; header `traceparent` (W3C) when the delete came from a request |

Fields can be added later; never rename or remove one (booking ignores unknown fields).

## How it is built

| Piece | Where | What it does |
|---|---|---|
| `outbox_events` | `user` Flyway V3 | same table as travel's (V2 + V3 there, one migration here) |
| `OutboxEventService.recordUserDeleted` | `user`, `messaging/outbox` | builds the body and the `traceparent`, saves the row; called by `UserService.delete` before the delete, in its transaction |
| `OutboxEventRelay` and the claim | `user`, `messaging/outbox` | copied from travel; publishes to `user.events` |
| `RabbitConfig` | `user`, `messaging` | declares `user.events` |
| `application.yml` | `user` | Vault `secret/user/rabbitmq`, host `rabbitmq`, vhost `travel-plan`, publisher confirms + returns + mandatory, `management.health.rabbit.enabled: false`, tracing sampling 1.0 |
| `UserDeletedListener` | `booking`, `event` | the consumer ([booking-api.md](booking-api.md#the-userdeleted-consumer)) |

## Proof

Tests (every `mvn verify`):

- `UserServiceTest`: the event is written before the delete, for a traveler, a manager and an
  admin; none for own account, last ADMIN, unknown id, manager with travels, travel down.
- `OutboxEventServiceTest`: the body has exactly `eventId`, `userId`, `occurredAt` (text); the
  stored `traceparent` is the propagator's, none outside a request.
- `OutboxEventRelayTest`: ack → marked sent; nack or returned → not marked.
- `UserPersistenceIntegrationTest` (PostgreSQL in Testcontainers, the first full-context test of
  `user`): Flyway runs 3 migrations, Hibernate validates the schema, a claimed row can't be claimed
  by a second worker until its claim expires.
- `UserDeletedListenerTest`, `DeletedEventsDatabaseTest` and `BookingApplicationTests` in
  booking: see [booking-api.md](booking-api.md#the-userdeleted-consumer).

End to end on the dev stack (2026-12-16, branch `feat/TP-16-user-deleted`). This is the phase 1
behaviour, when booking still deleted the rows; the TP-103 proof (row kept, `CANCELLED`, `user_id`
null) is in [booking-api.md](booking-api.md#proof-tp-103-deleted-events-dev-stack-2026-12-22).

- **RabbitMQ:** `user_svc` `^user\.events$  ^user\.events$  ^$`; binding
  `user.events → booking.user-deleted` (key `user.deleted`) and
  `booking.dlx → booking.user-deleted.dlq`. `user` restarted with the narrowed rights: no
  `ACCESS_REFUSED`.
- **Delete a traveler with a booking** (capacity-1 travel, traveler A booked, `DELETE` A): booking
  handled it at once,

```
booking-2 … UserDeletedListener : user.deleted 1ac6ba2e-…: user db5a14a8-… gone, 1 booking(s) deleted
```

- **Events sent while booking's queue didn't exist yet** (users deleted before the queue was
  declared): RabbitMQ returned them, the rows stayed unsent, and they were published when their
  claim expired after the queue existed: 4 events handled within 30 ms, nothing lost.
- **Outbox rows** (`user_db.outbox_events`): every `user.deleted` row with `published_at` and
  `traceparent` set; `booking.user-deleted.dlq` empty.
- **Postman** "Travel-Plan API", environment "Travel-Plan dev": 83 tests, 0 failures (also green
  on the server). The cascade check is at the end of folder "3. Bookings": capacity-1 travel,
  traveler 2 booked (201), `DELETE` traveler 2 (204), after 3 s the travel's bookings are `[]` and
  traveler 1 books the freed place (201).

## Known limits

- **A deleted user's access token works until it expires (at most 15 minutes), and subscribing
  does not call `user`, so a booking can be made in that time.** It stays `CONFIRMED` with the
  user's id, because `user.deleted` was already handled.
- **Up to ~1 s delay** between the delete and booking's clean-up (relay interval); up to ~60 s
  after a RabbitMQ outage (claim expiry).
- **Booking's "Retries exhausted" log line has no trace id:** booking continues the trace (its
  consumer span is a child of user's HTTP server span, TP-32, [observability.md](observability.md)),
  but that line is written after the consumer span's scope is closed. The error spans show every attempt.
- **Sent rows stay** in `outbox_events`; no clean-up job yet (one small row per deleted user).
- **New RabbitMQ rights need a root-token Ansible run** on the server: until then the new booking
  can't declare `user.events` and stays unhealthy ([deploy.md](ops/deploy.md)).
