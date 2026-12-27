# ADR-015: Deleting managers

- **Status:** Accepted. Implemented in TP-16: own account and last ADMIN → 409 (part 1, 2026-12-13); manager with travels → 409, `POST /api/travels/reassign`, and `travel` checks that a manager is a `TRAVEL_MANAGER` (part 2a, 2026-12-15), see [docs/users-api.md](../users-api.md). `user.deleted` through user's outbox, booking deletes the user's bookings and frees their places (part 2b, 2026-12-16, [docs/user-events.md](../user-events.md)). Amended 2026-12-15: bookings are deleted, not cancelled (TP-18).
- **Date:** 2026-12-02
- **Deciders:** Ayoub (sign-off), Youssef

## Context

The admin can delete any user. Deletes must cascade correctly.

Every travel has a manager (ADR-002). Users and travels are in different services and different databases (ADR-007). So the database cannot cascade from a user to their travels.

Deleting a traveler is simple: their bookings must be cancelled. Deleting a manager is not: their travels would have no owner.

## Decision

**A manager who still has travels cannot be deleted.**

- Before deleting a `TRAVEL_MANAGER`, `user` asks `travel` if this manager has travels.
- If yes, the API returns 409 with a clear message.
- The admin first moves the travels to another manager with a reassign endpoint in `travel`. Then the delete works.

**Admins are protected too.**

- An admin cannot delete their own account. The API returns 409.
- The last `ADMIN` cannot be deleted. The API returns 409. Otherwise nobody could log in to manage the system.

**Other users are deleted for real (hard delete).**

- `user` deletes the user and publishes `user.deleted` (ADR-005).
- `booking` receives the event and deletes that user's bookings (TP-18 deletes rows, no "cancelled" status).

## Not adopted

- **Deleting the manager's travels too.** One click would silently remove travels and cancel every traveler's bookings.
- **Keeping the travels with no manager.** Travels with no owner break the model that phase 2 builds on.
- **Soft delete (a "deleted" flag).** Every query would need to skip deleted users. More code and more bugs, for no phase 1 need.

## Consequences

- The admin cannot lose travels by accident.
- Deleting a manager takes two steps when they have travels: reassign, then delete.
- Deleting a user needs `travel` to be up (for managers) and RabbitMQ to deliver the event (for travelers).
- A deleted user is gone, and so are their bookings.
- A manager's travels are moved with one call, which also raises each travel's version, so an edit built on an older copy gets 409.

## Amendment (TP-103, 2026-12-22): a deleted user's bookings stay

The Decision says that `booking` deletes a deleted user's bookings. This changes.

**Before.** `booking` deleted the user's bookings.

**Now.** `booking` keeps them.

- An upcoming booking is cancelled, without a refund. Its place is free again.
- A trip that already started stays confirmed.
- Every booking of the user, cancelled ones included, loses its `user_id`. The web app shows "Deleted user".

**Why.** Trips, ratings and income need the history. The user is still deleted for real in `user`. Only an anonymous booking stays.

Details: `docs/booking-api.md` and `docs/user-events.md`.
