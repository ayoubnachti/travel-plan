# ADR-005: Cross-service consistency

- **Status:** Accepted
- **Date:** 2026-12-02
- **Deciders:** Ayoub (sign-off), Youssef

## Context

Each service owns its database (ADR-002). But some deletes must reach other services:

- when a user is deleted, their bookings must be cancelled;
- when a travel is deleted, its bookings must be cancelled.

There is no transaction across two databases. We need another way to keep the data in step.

## Decision

**Events through RabbitMQ.** A service publishes an event when something changes that other services care about. For now there are two events:

| Event | Published by | Used by |
|---|---|---|
| `user.deleted` | `user` | `booking` |
| `travel.deleted` | `travel` | `booking` |

**Transactional outbox.** A service does not send the event to RabbitMQ directly. It writes the event to an `outbox` table, in the same transaction as the change. A relay then reads the `outbox` table and publishes to RabbitMQ. So the change and the event are saved together, or not at all.

**Idempotent consumers.** An event can arrive more than once. The consumer stores each event id it has handled in a `processed_events` table. If the id is already there, it skips the event.

**Tracing.** The outbox row also stores the `traceparent` of the request. The relay sends it with the message. So one trace shows the whole path, from the delete request to the booking cancellation (ADR-012).

## Not adopted

- **Sending to RabbitMQ right after the database commit.** If the service crashes between the two, the event is lost.
- **Distributed transactions (two-phase commit).** Complex, slow, and poorly supported with RabbitMQ.
- **Direct calls instead of events** (for example `user` calls `booking` to cancel bookings). If `booking` is down, the delete fails or leaves orphan bookings.

## Consequences

- Deletes across services are not instant. They finish shortly after, when the event is handled.
- Every service that publishes needs an `outbox` table and a relay. Every service that consumes needs a `processed_events` table.
- RabbitMQ is one more component to run, secure and monitor.
- The same pattern can keep other databases in step later (for example Neo4j or a search index).

## Amendment (TP-103, 2026-12-22): booking keeps the bookings

**Before.** When `booking` received `travel.deleted` or `user.deleted`, it deleted the matching booking rows.

**Now.** `booking` keeps every row. Nothing is deleted.

- `travel.deleted`: the travel's active bookings are cancelled and their places freed. The travel copy is marked deleted, so a late subscribe gets 404.
- `user.deleted`: the user's upcoming bookings are cancelled, without a refund, and their places freed. A trip that already started stays confirmed. All the user's bookings lose their `user_id`.

**Why.** My trips, ratings and income need the history. A deleted row can't be counted or shown.

The outbox, the idempotent consumers and the tracing above do not change. Details: `docs/booking-api.md`.
