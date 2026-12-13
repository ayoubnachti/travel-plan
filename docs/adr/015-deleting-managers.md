# ADR-015: Deleting managers

- **Status:** Accepted (partly implemented in TP-16 part 1, 2026-12-13: own account and last ADMIN → 409, hard delete in `user`, [docs/users-api.md](../users-api.md). The manager-with-travels check, the reassign endpoint and `user.deleted` come in TP-16 part 2.)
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
- `booking` receives the event and cancels that user's bookings.

## Not adopted

- **Deleting the manager's travels too.** One click would silently remove travels and cancel every traveler's bookings.
- **Keeping the travels with no manager.** Travels with no owner break the model that phase 2 builds on.
- **Soft delete (a "deleted" flag).** Every query would need to skip deleted users. More code and more bugs, for no phase 1 need.

## Consequences

- The admin cannot lose travels by accident.
- Deleting a manager takes two steps when they have travels: reassign, then delete.
- Deleting a user needs `travel` to be up (for managers) and RabbitMQ to deliver the event (for travelers).
- A deleted user is gone. Their bookings stay, marked as cancelled.
