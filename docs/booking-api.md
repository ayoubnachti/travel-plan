# Bookings API

Subscriptions to travels (TP-18, Let's Travel L5 in TP-103). A traveler subscribes to a travel,
sees their trips and cancels; an `ADMIN` can still add a traveler as in phase 1 (ADR-002). Lives in
the `booking` service, behind the gateway at `https://travel.ayoubnachti.dev/api/bookings` (dev:
`http://127.0.0.1:8080/api/bookings`). Contract: [contracts.md](contracts.md) sections 4 and 9.
Login and tokens: [auth.md](auth.md). Tables: [schema.md](schema.md#booking_db-tp-18-tp-103). Error
format: ADR-020. Cross-service consistency: ADR-005.

## Explain it in the audit

1. **Who can call** (contracts section 9): subscribe, cancel, My trips, places left and one booking
   need any role; the subscriber list and `/internal/bookings/active` need `TRAVEL_MANAGER` (their own
   travels) or `ADMIN`; everything else, the `ping` routes included, needs `ADMIN`. 401 without a
   token. `SecurityConfig` checks the minimum role; `BookingService` checks the ownership (403 "not
   yours"). A `TRAVELER` asking for someone else's booking gets 403 without a call to `travel`.
2. **Subscribe myself** reads the travel from `travel`, through Eureka and with the caller's token
   (does it exist, who manages it, when does it start, what is its capacity?). It does not ask
   `user`: the token says who you are. **Add a traveler** (`ADMIN`, with `userId`) also asks `user`
   (does the user exist, is it a `TRAVELER`?). If one of them is down, the answer is a 503
   ProblemDetail, not a 500, and nothing changes.
3. **The 3-day rule** (contracts section 1): a traveler can subscribe or cancel while the start date
   minus today (UTC) is 3 days or more. For a travel on January 10, the last day is January 7. It
   is written once (`ThreeDayRule`) and tested at 4, 3, 2, 0 and -1 days with a fixed clock. The
   travel's manager and an `ADMIN` can cancel until the travel starts.
4. **No overbooking:** each travel has one row in `travel_seats`. Subscribing locks that row
   (`SELECT … FOR UPDATE`, ADR-007), checks "already subscribed?" and "full?", then takes a place,
   all in one short transaction. Two requests for the last place, even on the two replicas, run one
   after the other: the second gets 409. The HTTP calls happen before the lock, so the lock is held
   only for a few SQL statements. Proven by `BookingConcurrencyTest` against a real PostgreSQL:
   20 requests at once on 5 places → exactly 5 bookings.
5. **Cancelled bookings stay:** a cancel sets `status = CANCELLED` and `cancelled_at`, and frees
   the place. Only active bookings (`PENDING`, `CONFIRMED`) count as "already subscribed", so a
   traveler can subscribe again: a new row. The cancel changes the row only if it is still active
   and gives the place back only then, under the same lock: 20 cancels of one booking at once free
   exactly one place (`SubscriptionDatabaseTest`), and all of them answer 204.
6. **Deleting a travel keeps its bookings** (TP-103): `travel` first asks
   `GET /internal/bookings/active` and refuses the delete with 409 while the travel has an active
   booking (503 if booking does not answer, [travel-api.md](travel-api.md)). Then it publishes
   `travel.deleted` to RabbitMQ. Booking's consumer creates and locks the travel's `travel_seats` row (the same lock as
   subscribing), cancels every active booking, sets `booked` to 0 and marks the travel copy
   deleted. Nothing is deleted: trips, ratings and income need the history. A subscribe that waited
   on the lock then sees the deleted copy and gets 404, so no active booking is left on a deleted
   travel (`DeletedEventsDatabaseTest` runs both at once 40 times). Normally there is nothing left
   to cancel; the consumer still does it for a subscribe that slips in between travel's check and
   its delete.
7. **Deleting a user cancels their upcoming bookings and makes all of them anonymous** (TP-16,
   TP-103): `user` publishes `user.deleted`. Booking's consumer, for each travel the user has an
   active booking on (in travel id order), locks that travel's `travel_seats` row. If the travel
   starts today or later (from booking's copy: the consumer has no token to ask `travel`), or has no
   copy, it cancels the booking without a refund and gives the place back. A travel that already
   started keeps its `CONFIRMED` booking. Then every booking of the user, cancelled ones included,
   gets `user_id = null`. Feedback rows keep their rating and comment with `feedback.user_id = null`;
   reports keep their reason and target with `reports.reporter_id = null`.
8. **Each event is handled once:** RabbitMQ can deliver a message twice. The consumer writes the
   event id in `processed_events` in the same transaction as its work; the second delivery finds
   it and does nothing. A message that keeps failing is retried 3 times, then moved to a
   dead-letter queue, never lost and never looping.
9. **The travel copy follows `travel.saved`** (TP-103): every create, update, reassign and
   republish in `travel` sends the whole travel. Booking's reader replaces its copy when the version
   is the same or higher, ignores an older one, and never touches a deleted travel. My trips shows
   the new title and dates within seconds, and `canCancel` follows the new start date.

## Endpoints

### Feedback and reports (L8)

`POST /api/feedback` returns 201 with `{id, travelId, userId, rating, comment, createdAt}`. Ratings
are 1–5, comments are optional and limited to 2000 characters, and the caller needs a confirmed
booking whose copied travel end date is in the past. A second rating for the same user and travel is
409. `GET /api/feedback` accepts either `travelId` or `managerId`, or no filter for admins. It returns
pages of `{id, travelId, userId, rating, comment, createdAt, travelTitle, userName}`. Deleted users
have a null `userName`.

`POST /api/reports` accepts `TRAVEL`, `MANAGER` or `TRAVELER`, with a 1–2000 character reason. It
returns 201 with `{id, reporterId, targetType, targetId, reason, createdAt}`. Self reports return 400;
duplicate reports and targets with the wrong role return 409; unknown targets return 404. Travel
targets must exist in `travel_copies` and not be deleted. Manager/traveler IDs are checked with
`GET /api/users/names?ids=` and must have the corresponding role. `GET /api/reports` is admin only and
returns pages of `{id, reporterId, targetType, targetId, reason, createdAt, travelTitle,
reporterName, targetName}`. Deleted reporters have a null `reporterName`; deleted user targets show
`Deleted user`. `page` defaults to 0 and `size` to 20 (maximum 100); both lists have Previous/Next
navigation in the frontend.

Traveler stats include `reports` only for admins and for the traveler themself; the field is omitted
for managers. Managers can view profiles only when the traveler has a pending or confirmed booking on
one of their travels. Manager `travelerCount` counts distinct users with confirmed bookings only.
See [contracts.md](contracts.md#feedback-and-reports-booking-l8).

V3 is still a development migration. If its old version has already been applied to the dev database,
remove the two L8 tables and the recorded V3 migration before rebuilding booking:

```sql
DROP TABLE feedback;
DROP TABLE reports;
DELETE FROM flyway_schema_history WHERE version = '3';
```

Run those statements in `booking_db` only when resetting the development schema; they remove the
existing L8 rows.

All need `Authorization: Bearer <access token>`. Every error body is `application/problem+json`.

| Method and path | Who | Request | Success | Errors |
|---|---|---|---|---|
| `POST /api/bookings` (subscribe myself) | any role | `{"travelId"}` | 201, `Location: /api/bookings/{id}`, booking | 400; 404 no such travel (or deleted); 409 you manage this travel, fewer than 3 days left, already started, already subscribed, full; 503 `travel` not available |
| `POST /api/bookings` (add a traveler) | `ADMIN` | `{"travelId","userId"}` | 201, as above | 400; 403 `userId` from someone who is not `ADMIN`; 404 no such user / travel; 409 already started, not a `TRAVELER`, already subscribed, full; 503 |
| `DELETE /api/bookings/{id}` (cancel) | the subscriber, the travel's manager, `ADMIN` | | 204, also when already cancelled | 400 id not a UUID; 403 not yours; 404; 409 too late; 503 `travel` not available (nothing changed) |
| `GET /api/bookings/me` (My trips) | any role | | 200 list of my bookings, whatever the status, latest `startDate` first, each with `canCancel` and `travel` | |
| `GET /api/bookings/places?travelId=` | any role | `travelId` required | 200 `{"travelId","capacity","placesLeft"}` | 400; 404 unknown travel; 503 |
| `GET /api/bookings?travelId=` (subscriber list) | the travel's manager, `ADMIN` | `travelId` required | 200 active bookings, oldest first; an `ADMIN` gets `[]` for an unknown travel | 400; 403 not your travel; 404 unknown travel (manager); 503 |
| `GET /api/bookings/{id}` | the subscriber, the travel's manager, `ADMIN` | | 200 booking | 400 id not a UUID; 403; 404 |
| `GET /internal/bookings/active?travelId=` | `travel`, with the token of the person deleting (`TRAVEL_MANAGER` or `ADMIN`) | `travelId` required | 200 `{"active": n}`, 0 for an unknown travel | 400; 401 without a token. Never routed by the gateway |

A booking in a response (contracts section 4):
`{"id","travelId","userId","createdAt","status","amountPaid","paidWith","paymentId","cancelledAt"}`.
In L5 every booking is `CONFIRMED` with `amountPaid` 0, `paidWith` and `paymentId` `null`, whatever
the price: payment is L7.

Checks on `POST`, in this order:

1. 400 invalid body.
2. 403 `userId` sent by someone who is not `ADMIN`, even with their own id.
3. 404: the user (add a traveler only), then the travel.
4. 409, subscribe myself only: you manage this travel; fewer than 3 days left.
5. 409: the travel has started (`startDate` before today UTC); the added user is not a `TRAVELER`
   (add a traveler only); then, under the row lock: 404 if the travel copy is marked deleted
   (`travel.deleted` already handled; same message as an unknown travel, nothing saved, the
   transaction rolls back); already subscribed (active bookings only); full
   (`This travel is full (capacity N).`).

When the booking is made, booking also saves its copy of the travel (title, dates, price, capacity,
manager, version) in `travel_copies`, in the same transaction (`TravelCopyWriter`): a newer or same
version replaces it, an older one is ignored, a deleted travel's copy is never touched. The
[`travel.saved` reader](#the-travelsaved-reader) writes it the same way between subscriptions. The
copy is for reads (My trips); the rules above always read the travel from `travel`. Until L4,
`travel` sends no price: the copy gets 0.

How the read routes decide:

- **My trips** is one SQL query (`MyTripsReader`): my bookings `LEFT JOIN travel_copies`, no call to
  `travel`. Order: latest `startDate` first, then the bookings whose copy has no details (none yet,
  or a deleted travel's empty copy) last. `travel` is `{"title","startDate","endDate","managerId"}`
  from the copy, or `null` when the copy has no details. `canCancel` is true when the booking is
  active, the travel is not deleted, and the 3-day rule holds on the copy's `startDate`.
- **Places left:** capacity read from `travel`, places taken from `travel_seats` (no row = 0),
  `placesLeft = max(0, capacity - taken)`: never below 0, even after the capacity was lowered.
- **Subscriber list:** an `ADMIN` gets it without a call to `travel`. A manager: the travel is read
  from `travel`, 404 if unknown, 403 if its `managerId` is not theirs.
- **One booking:** the subscriber or an `ADMIN` without a call to `travel`. A manager: compared
  with the travel's `managerId`, 403 if not theirs or if the travel is gone. Anyone else: 403.
- **Active count:** `PENDING` and `CONFIRMED` bookings of the travel.

Checks on `DELETE`, in this order:

1. 404 unknown booking.
2. 403 if you are not the subscriber, the travel's manager or an `ADMIN`. A `TRAVELER` who is not
   the subscriber gets it without a call to `travel`. If you are both subscriber and manager, the
   manager's right applies.
3. Already `CANCELLED`: 204, nothing changes.
4. 409 too late: the subscriber needs 3 or more days left; the manager and an `ADMIN` can cancel
   until the travel starts (a travel starting today has not started).
5. Under the row lock: `CANCELLED` and `cancelled_at`, only if still active; the place comes back
   only if the row changed. The seats row is never deleted; a deleted travel's bookings are already
   `CANCELLED`, so cancelling one is a 204 at step 3.

If `travel` answers 404 (the travel is gone), the subscriber and an `ADMIN` can still cancel, and a
manager gets 403. If `travel` does not answer: 503, nothing changes. L7 adds the refund before the
cancel (a comment in `BookingService.cancel` marks the place).

## The `travel.deleted` consumer

| RabbitMQ object | Declared by | What it is |
|---|---|---|
| exchange `travel.events` (topic, durable) | `travel` and `booking` (same arguments, so either can start first) | where `travel` publishes its events |
| queue `booking.travel-deleted` (durable) | `booking` | bound to `travel.events` with key `travel.deleted`; dead-letters to `booking.dlx` |
| exchange `booking.dlx` (direct) + queue `booking.travel-deleted.dlq` | `booking` | messages rejected after their retries wait here to be looked at |

Message body (from `travel`'s outbox, TP-17 part 2, [travel-events.md](travel-events.md)):
`{"eventId":"<uuid>","travelId":"<uuid>","occurredAt":"<ISO-8601>"}`.

Handling, in one transaction (`TravelDeletedListener`, TP-103):

1. Insert `eventId` in `processed_events` (`ON CONFLICT DO NOTHING`); nothing inserted → already
   handled, stop.
2. Create the `travel_seats` row if it is missing, and lock it (`SELECT … FOR UPDATE`). Always, so a
   subscribe running at the same time waits.
3. Cancel every active booking of the travel (`CANCELLED`, `cancelled_at` = now) and set `booked`
   to 0. Once `travel` checks before deleting there should be none, but a race can leave one.
4. Mark the copy deleted: set `deleted_at` and keep the details. No copy → a row with only
   `travel_id` and `deleted_at`. Already deleted → the first date stays.

Nothing is deleted: not the bookings, not the seats row, not the copy. A later `travel.saved` for
that travel changes nothing ("deleted wins"). Any error rolls everything back; Spring retries 3 times
(1 s, 2 s, 4 s), then rejects the message without requeue → DLQ. Settings:
`spring.rabbitmq.listener.simple.*` in `application.yml`.

Tests: `TravelDeletedListenerTest` (order of the steps, a travel without bookings is still locked
and marked, repeat ignored, broken JSON and missing ids rejected, tracing) and
`DeletedEventsDatabaseTest` against a real PostgreSQL (one active and one cancelled booking: both
stay `CANCELLED`, the old `cancelled_at` unchanged, `booked` 0, the copy keeps its title; no copy and
no seats row; subscribe afterwards → 404 with nothing saved, not even a seats row; subscribe and
`travel.deleted` at once, 40 times; My trips shows the trip `CANCELLED` with its title; each event
twice).

RabbitMQ is not part of booking's `/actuator/health` (`management.health.rabbit.enabled: false`,
TP-17): a broker outage must not remove booking from Eureka and the gateway; the listener reconnects
by itself ([travel-events.md](travel-events.md)).

## The `user.deleted` consumer

| RabbitMQ object | Declared by | What it is |
|---|---|---|
| exchange `user.events` (topic, durable) | `user` and `booking` (same arguments) | where `user` publishes its events |
| queue `booking.user-deleted` (durable) | `booking` | bound to `user.events` with key `user.deleted`; dead-letters to `booking.dlx` |
| queue `booking.user-deleted.dlq` | `booking` | on the same `booking.dlx` |

Message body (from `user`'s outbox, TP-16, [user-events.md](user-events.md)):
`{"eventId":"<uuid>","userId":"<uuid>","occurredAt":"<ISO-8601>"}`.

Handling, in one transaction (`UserDeletedListener`, TP-103):

1. Insert `eventId` in `processed_events`; nothing inserted → already handled, stop.
2. For each travel the user has an active booking on, in travel id order: lock the `travel_seats`
   row (`SELECT … FOR UPDATE`).
3. If the travel is **upcoming**, cancel the booking without a refund (contracts section 7) and,
   only if a row changed, `booked - 1`.
4. At the end, set `user_id` to `null` on **all** the user's bookings, cancelled ones included.

"Upcoming" is read from `travel_copies`, because a listener has no token to call `travel`. "Today"
comes from the `Clock` bean (UTC).

| Copy | Result |
|---|---|
| `start_date` is today or later | `CANCELLED`, place freed |
| `start_date` is before today | stays `CONFIRMED`, without a user |
| no copy, or a copy without details | `CANCELLED`, place freed: a deleted user must not keep a place |

The sorted order means two `user.deleted` consumers sharing travels lock in the same order and
can't deadlock; subscribing, cancelling and `travel.deleted` hold a single seats lock. Errors,
retries and DLQ: same as `travel.deleted`.

A booking without a user belongs to nobody: only the travel's manager and an `ADMIN` can read or
cancel it. My trips never lists it.

Tests: `UserDeletedListenerTest` (cancel and give back per upcoming travel in order, then remove the
user; started travel kept; no copy cancelled; booking no longer active gives no place back; a user
with only cancelled bookings still loses the id; repeat ignored; broken JSON and missing ids
rejected; tracing), `DeletedEventsDatabaseTest` against a real PostgreSQL (bookings on a future
travel, one starting today, one that started yesterday, one with no copy and one already cancelled,
plus another traveler's booking; status, `user_id` and `booked` checked for each; the same event
twice) and `BookingApplicationTests`. End to end: [user-events.md](user-events.md#proof).

`booking_svc` rights on the vhost: configure and read `travel.events` + `user.events` + `booking.*`,
write `booking.*` ([data-stores.md](ops/data-stores.md)).

## Booking and feedback events (L9)

Booking V4 adds `outbox_events`. A successful booking insert records `booking.confirmed` in the same
transaction. A cancellation records `booking.cancelled` only when a currently `CONFIRMED` row was
changed to `CANCELLED`; cancelling a `PENDING` booking emits no event. A feedback insert records
`feedback.saved` in the same transaction. The bodies match [contract section 7](contracts.md#bookingconfirmed-and-bookingcancelled-from-booking-l9):
booking events contain `eventId`, `occurredAt`, `bookingId`, `travelId`, and `userId`; feedback events
contain `eventId`, `occurredAt`, `feedbackId`, `travelId`, `userId`, and `rating`.

The outbox relay sends to durable topic exchange `booking.events`, with the event name as routing key,
the event id as RabbitMQ `message_id`, JSON content type, and the stored traceparent. It marks rows
published only after a broker confirm and no return. Published rows stay in PostgreSQL.

`POST /api/bookings/republish` is ADMIN-only and returns `202 { "published": n }`. It writes fresh
events for every currently confirmed booking and every feedback row that still has a user id. It
resets retained `booking.cancelled` outbox rows to pending for delivery again. This supports seeding a
new graph from current data while preserving only cancellations known to have been previously
confirmed. Old cancellations from before V4 have no event history and cannot be reconstructed safely.

Catalog reads these messages through independent `catalog.graph-*` queues; details, graph ordering,
idempotency, and recommendation scoring are in [recommendations.md](recommendations.md).

## The `travel.saved` reader

| RabbitMQ object | Declared by | What it is |
|---|---|---|
| queue `booking.travel-saved` (durable) | `booking` | bound to `travel.events` with key `travel.saved`; dead-letters to `booking.dlx` using key `booking.travel-saved.dlq` |
| queue `booking.travel-saved.dlq` (durable) | `booking` | bound to `booking.dlx` with key `booking.travel-saved.dlq`; holds messages rejected after retries |

`TravelSavedListener` (TP-103) reads the queue. The queue was declared in L4, so the events sent
before the reader existed waited there and are read when it starts. The event body and the outbox
are in [travel-events.md](travel-events.md#travelsaved-l4). In one transaction:

1. Continue the trace from the message's `traceparent` (as the delete readers do).
2. Read only what the copy needs: `eventId`, `travelId`, `version`, `title`, `startDate`, `endDate`,
   `price`, `capacity`, `managerId`. Other fields (description, the four lists, `occurredAt`,
   fields added later) are ignored.
3. One of these nine missing or `null`: a broken message. It throws, is retried 3 times, then goes to
   `booking.travel-saved.dlq`. Nothing gets a default: `version` and `capacity` are read as boxed
   numbers, so a missing one is `null`, never 0. A price or a version of 0 is valid.
4. Insert the event id in `processed_events`: already there → done.
5. `TravelCopyWriter.save`, one SQL statement on one row: no copy → insert; same or higher version
   → replace the whole copy ("same" lets a republish repair a wrong copy); lower version → kept;
   deleted travel → kept ("deleted wins"). A kept copy is not an error: one log line with the event
   id, the travel id and the event's version, and the message is done.

No `travel_seats` lock: the reader writes one row in one statement, and a subscribe takes the seats
lock before it writes the copy. Proof: `TravelSavedListenerTest` (valid message, each of the nine
fields missing or `null`, 0 as price and version, repeated event, tracing) and
`TravelSavedDatabaseTest` against a real PostgreSQL (new copy, higher version, same version repairs
a wrong copy, lower version ignored, deleted travel ignored, My trips shows the new title and date
and `canCancel` follows the date).

## Proof (dev stack, 2026-12-15)

Phase 1 behaviour, when the consumers still deleted the rows. The TP-103 proof is the next section.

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

## Proof, TP-103 deleted events (dev stack, 2026-12-22)

`booking` rebuilt alone (`up -d --build --no-deps --wait booking`, volumes kept): both replicas
healthy. Throwaway manager, two travelers and two travels starting 2027-01-21, all through the
gateway:

- **Delete a travel that has a subscriber:** Alice subscribed (201), the admin deleted the travel
  (204). `GET /api/bookings/me` then shows the trip `CANCELLED`, `canCancel: false`, with its
  title. The row is kept, `travel_seats.booked` is 0, and the copy has `deleted_at` and its title.
- **Delete a traveler booked on a future travel:** Bob subscribed (201, `placesLeft` 2 of 3), the
  admin deleted Bob (204). `placesLeft` is back to 3. In `booking_db` the row is `CANCELLED` with
  `user_id` null, and no row has Bob's id any more.

```
TravelDeletedListener : travel.deleted 2dbc0982-…: travel 40563654-… marked deleted, 1 active booking(s) cancelled
UserDeletedListener   : user.deleted bec16f3c-…: user 406514fb-… gone, 1 booking(s) cancelled, 1 kept without a user
```

No `Retries exhausted` and no error in booking's log. `booking.travel-deleted.dlq` and
`booking.user-deleted.dlq` got no new message (1 and 0 before and after; the 1 is the `{not json`
test of 2026-12-15). The event arrives about 1 to 3 s after the delete (outbox relay interval): a
read right after the delete can still show the old state.

## Known limits

- **Booking rows are never deleted** (TP-103): a cancel, a deleted travel and a deleted user all
  keep the row. Throwaway bookings made on the dev stack stay in `booking_db` too.
- **The travel copy lags `travel` by a few seconds** (outbox relay every second, then the reader).
  In that window My trips can still show the old title, dates or `canCancel`; `DELETE` reads the
  live date from `travel`, so a travel just moved closer can answer 409 while Cancel still shows.
- **Capacity lowered below the current bookings** (in `travel`): existing bookings stay; new ones
  get 409 until enough are removed.
- **Booking acts with the caller's token** when it calls `travel` and `user`; it has no service
  identity of its own ([auth.md](auth.md)).
- **No retry from booking to `travel` / `user`:** in the ~20–30 s after one of their replicas is
  killed, a booking may get a 503 if Eureka still lists the dead replica (the gateway retries reads,
  booking doesn't).
- **A deleted user's access token works until it expires (at most 15 minutes), and subscribing
  does not call `user`, so a booking can be made in that time.** It stays `CONFIRMED` with the
  user's id, because `user.deleted` was already handled.
- **`configure` on `travel.events` and `user.events`** also lets `booking_svc` delete them. Booking
  never does; it is the price of declaring them whatever service starts first.
- **Messages in the DLQ** are only looked at by hand (RabbitMQ UI); nothing alerts on them yet.

## Statistics (TP-108)

Both endpoints require an access token. Statistics are calculated using plain SQL
against `booking_db`; no HTTP calls to `travel`, `user` or `payment` are made.

### Income definition

Income is the sum of `bookings.amount_paid` for bookings with status `CONFIRMED`.

- `CANCELLED` and `PENDING` bookings are excluded.
- Monthly income is grouped by the UTC calendar month of `bookings.created_at`.
  Bookings are currently created directly as `CONFIRMED`; there is no `confirmed_at` column.
- Monthly series contain the current UTC month and previous 11 months, oldest first.
  Months without income have a value of zero.
- Unless explicitly described as lifetime data, income statistics cover the last 12 months.
- Upcoming bookings cancelled after user deletion are cancelled without a refund.
  They are excluded because their status becomes `CANCELLED`.

### Manager dashboard

`GET /api/stats/managers/me`

Requires `TRAVEL_MANAGER`. The manager is identified from the authenticated principal.
Other roles receive `403`.

Response fields:

- `totalIncome`: confirmed booking income for the manager's travels during the last 12 months.
- `monthlyIncome`: 12 monthly income values, oldest first.
- `travelCount`: lifetime number of organized travels, including deleted travels.
- `travelerCount`: lifetime number of distinct travelers with confirmed bookings
  on the manager's travels. Cancelled bookings and anonymized users are excluded.
- `travels`: one entry per organized travel, including deleted travels. Each entry has
  `travelId`, `title`, `startDate`, `endDate`, `income`, `averageRating` and `ratingCount`.
  Travel income covers the last 12 months. Ratings include all feedback; `averageRating`
  is `null` and `ratingCount` is `0` when no ratings exist.

### Admin dashboard

`GET /api/stats/admin`

Requires `ADMIN`. Other roles receive `403`.

Response fields:

- `monthlyIncome`: 12 monthly income values, oldest first.
- `managers`: all managers ranked by score, descending. Each entry has `managerId`,
  `score`, `income`, `averageRating`, `ratingCount`, `reportCount` and `travelCount`.
- `topTravels`: up to five travels with the highest confirmed booking income during
  the last 12 months. Each entry has `travelId`, `title`, `managerId`, `income`,
  `averageRating` and `ratingCount`.
- `travelCount`: lifetime number of travels organized by all managers, including deleted ones.
- `recentTravels`: up to ten travels ordered by `startDate` descending, including deleted
  travels. Each entry has `travelId`, `title`, `managerId`, `startDate`, `endDate` and `deleted`.

### Manager score

The approved manager score formula is:

    score = max(0,
        (averageRating / 5) * 50
        + (managerIncome / bestManagerIncome) * 50
        - reportCount * 10
    )

Rules:

- The rating contribution is zero when the manager has no ratings.
- The income contribution is zero when the manager has no income or no manager has income.
- `bestManagerIncome` is the highest last-12-month income among all managers in the ranking.
- `reportCount` includes every report targeting the manager
  (`target_type = 'MANAGER'`) and every report targeting one of the manager's travels
  (`target_type = 'TRAVEL'`). No report status or validity filter is applied.
- The score cannot be negative and has a maximum of 100.
- Ratings include all feedback for the manager's travels.

### Historical attribution and deleted travels

Travel history is retained in `travel_copies`, including deleted travels.
Deleted travels remain included in lifetime travel counts and historical statistics.

`travel_copies.manager_id` represents the current manager assigned to a travel.
There is no historical ownership snapshot. Income, ratings and travel-targeted reports
are therefore attributed using the current `manager_id`. Reassigning a travel changes
which manager receives its historical statistics.

### Data sources

Statistics queries use the `bookings`, `travel_copies`, `feedback` and `reports`
tables in `booking_db`.
