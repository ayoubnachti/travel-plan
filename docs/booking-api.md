# Bookings API

Travelers per travel for the admin dashboard (TP-18). A traveler is a `TRAVELER` user with a booking
on a travel (ADR-002). Lives in the `booking` service, behind the gateway at
`https://travel.ayoubnachti.dev/api/bookings` (dev: `http://127.0.0.1:8080/api/bookings`).
Login and tokens: [auth.md](auth.md). Tables: [schema.md](schema.md#booking_db-tp-18). Error format:
ADR-020. Cross-service consistency: ADR-005.

## Explain it in the audit

1. Every route needs an `ADMIN` access token, like every API in phase 1 (401 without, 403 with
   another role).
2. Adding a traveler asks two other services first, through Eureka and with the caller's token:
   `user` (does the user exist, is it a `TRAVELER`?) and `travel` (does the travel exist, has it
   started, what is its capacity?). If one of them is down, the answer is a 503 ProblemDetail, not
   a 500.
3. **No overbooking:** each travel has one row in `travel_seats`. Adding a traveler locks that row
   (`SELECT … FOR UPDATE`, ADR-007), checks "already booked?" and "full?", then takes a place, all
   in one short transaction. Two requests for the last place, even on the two replicas, run one
   after the other: the second gets 409. The HTTP calls happen before the lock, so the lock is held
   only for a few SQL statements. Proven by `BookingConcurrencyTest` against a real PostgreSQL:
   20 requests at once on 5 places → exactly 5 bookings.
4. **Deleting a travel deletes its bookings (cascade across services):** `travel` publishes
   `travel.deleted` to RabbitMQ; booking's consumer deletes the travel's `travel_seats` row, and
   the database deletes its bookings with it (`ON DELETE CASCADE`).
5. **Each event is handled once:** RabbitMQ can deliver a message twice. The consumer writes the
   event id in `processed_events` in the same transaction as the delete; the second delivery finds
   it and does nothing. A message that keeps failing is retried 3 times, then moved to a
   dead-letter queue, never lost and never looping.

## Endpoints

All need `Authorization: Bearer <ADMIN access token>`. Every error body is
`application/problem+json`.

| Method and path | Request | Success | Errors |
|---|---|---|---|
| `POST /api/bookings` | `{"travelId","userId"}` | 201, `Location: /api/bookings/{id}`, booking | 400 missing or invalid id; 404 no such travel / user; 409 not a `TRAVELER`, travel already started, already booked, travel full; 503 `travel` or `user` not available |
| `GET /api/bookings?travelId=` | `travelId` required | 200 list, oldest first (no paging: never more than the capacity) | 400 missing or invalid `travelId` |
| `GET /api/bookings/{id}` | | 200 booking | 400 id not a UUID, 404 |
| `DELETE /api/bookings/{id}` | | 204 (the place is free again) | 400, 404 |

A booking in a response: `{"id","travelId","userId","createdAt"}`. Names and travel details come
from `/api/users/{id}` and `/api/travels/{id}`.

Checks on `POST`, in this order: user exists (404) → user is a `TRAVELER` (409) → travel exists (404)
→ travel has not started, `startDate` before today UTC (409) → under the row lock: not already
booked (409) → a place is left (409 `This travel is full (capacity N).`).

## The `travel.deleted` consumer

| RabbitMQ object | Declared by | What it is |
|---|---|---|
| exchange `travel.events` (topic, durable) | `travel` and `booking` (same arguments, so either can start first) | where `travel` publishes its events |
| queue `booking.travel-deleted` (durable) | `booking` | bound to `travel.events` with key `travel.deleted`; dead-letters to `booking.dlx` |
| exchange `booking.dlx` (direct) + queue `booking.travel-deleted.dlq` | `booking` | messages rejected after their retries wait here to be looked at |

Message body (from `travel`'s outbox, TP-17 part 2, [travel-events.md](travel-events.md)):
`{"eventId":"<uuid>","travelId":"<uuid>","occurredAt":"<ISO-8601>"}`.

Handling, in one transaction: insert `eventId` in `processed_events` (`ON CONFLICT DO NOTHING`);
nothing inserted → already handled, stop; else delete the `travel_seats` row (cascade deletes the
bookings). Any error rolls both back; Spring retries 3 times (1 s, 2 s, 4 s), then rejects the
message without requeue → DLQ. Settings: `spring.rabbitmq.listener.simple.*` in `application.yml`.

RabbitMQ is not part of booking's `/actuator/health` (`management.health.rabbit.enabled: false`,
TP-17): a broker outage must not remove booking from Eureka and the gateway; the listener reconnects
by itself ([travel-events.md](travel-events.md)).

`booking_svc` rights on the vhost: configure and read `travel.events` + `booking.*`, write
`booking.*` ([data-stores.md](ops/data-stores.md)).

## Proof (dev stack, 2026-12-15)

**API** — Postman collection "Travel-Plan API" (Runner, environment "Travel-Plan dev"): 64 tests,
0 failures. It creates a manager, two travelers, a capacity-1 travel and a travel that started
yesterday, then checks: 201 + `Location`; 409 already booked, full, not a TRAVELER (the admin),
already started; 404 unknown travel and unknown user; 400 missing `userId`; list = 1 traveler;
remove 204, remove again 404; the freed place can be booked again (201).

**Concurrency** — `BookingConcurrencyTest` (Testcontainers, `postgres:18.7`, runs in every
`mvn verify`): 20 threads book a capacity-5 travel at the same moment → 5 succeed, 15 × 409,
`booked = 5`; the same traveler 20 times at once → 1 booking.

**Consumer** — real travel with one booking, message published by hand in the RabbitMQ UI
(exchange `travel.events`, key `travel.deleted`):

```
booking-2 … TravelDeletedListener : travel.deleted 22222222-…: travel bffdbc0f-…-840f55a48e39 gone, 1 booking(s) deleted
booking-1 … TravelDeletedListener : travel.deleted 22222222-… already handled: ignored
booking-2 … RejectAndDontRequeueRecoverer : Retries exhausted for message (Body:'[B@…(byte[9])' … receivedRoutingKey=travel.deleted …)
```

The same event reached the other replica the second time and was ignored (dedupe works across
replicas). `{not json` was retried, then moved to `booking.travel-deleted.dlq`. The travel's list
of travelers was empty afterwards. `booking_svc` rights:
`travel-plan  ^(travel\.events|booking\..*)$  ^booking\..*$  ^(travel\.events|booking\..*)$`.

**End to end** (delete a real travel → its bookings disappear, no hand-published message): proof in
[travel-events.md](travel-events.md#proof). Postman: Cleanup → "Delete travel", then "Bookings of
the deleted travel" returns `[]`.

## Known limits

- **No booking history:** removing a traveler or deleting a travel deletes the booking rows.
- **Capacity lowered below the current bookings** (in `travel`): existing bookings stay; new ones
  get 409 until enough are removed.
- **Booking acts with the caller's token** when it calls `travel` and `user`; it has no service
  identity of its own ([auth.md](auth.md)).
- **No retry from booking to `travel` / `user`:** in the ~20–30 s after one of their replicas is
  killed, a booking may get a 503 if Eureka still lists the dead replica (the gateway retries reads,
  booking doesn't).
- **A travel deleted while a booking for it is being made** can leave that one booking behind: the
  HTTP check passed just before the delete, and the `travel.deleted` message was already handled.
  The window is a few milliseconds.
- **`configure` on `travel.events`** also lets `booking_svc` delete that exchange. Booking never
  does; it is the price of declaring it whatever service starts first.
- **Messages in the DLQ** are only looked at by hand (RabbitMQ UI); nothing alerts on them yet.
- **`user.deleted`** (delete a user's bookings) comes with TP-16 part 2, same consumer pattern.
