# ADR-002: Service boundaries

- **Status:** Accepted
- **Date:** 2026-12-02
- **Deciders:** Ayoub (sign-off), Youssef

## Context

The brief asks for microservices. Each service must deploy, update and scale on its own. The system must keep working when one service fails.

The admin manages users, travels, travelers and payment methods. Deletes and updates must cascade.

Two words need a clear meaning first:

- A **traveler** is a person who joins a travel. Travelers will log in later, so a traveler is a user.
- A **travel** is an offer run by a travel manager. It has destinations, dates, duration, activities, accommodation and transportation.

## Decision

We have six backend services. Each one is its own Maven project in `backend/<service>`. Each one owns its data.

| Service | What it owns | Database |
|---|---|---|
| `gateway` | The single entry point: routing, token and role check, retry, circuit breaker | none |
| `discovery` | The service registry (Eureka) | none |
| `user` | Users, roles, passwords, login, tokens | `user_db` |
| `travel` | Travels with their destinations, activities, accommodations and transports; the manager of each travel | `travel_db` |
| `booking` | Which traveler joins which travel; places left per travel | `booking_db` |
| `payment` | Payment methods (Stripe, PayPal), test payments, transactions | `payment_db` |

Rules:

- A traveler is a user with the `TRAVELER` role (in `user`) plus their bookings (in `booking`).
- Every travel has one manager. The manager is a user with the `TRAVEL_MANAGER` role.
- A service never reads another service's database. It calls that service's API or listens to its events.
- Direct calls go through the registry (`lb://<service>`):
  - `booking` calls `travel` to check places and dates;
  - `user` calls `travel` to check if a manager still has travels.
- Deletes across services use events. `booking` listens to `user.deleted` and `travel.deleted` (ADR-005).
- Deletes inside one database use foreign keys (ADR-007).
- The Admin SPA is a separate frontend. It only talks to the gateway.

## Not adopted

- **A separate `traveler` service.** It would copy the user's identity and password. Deleting a user would need one more cascade.
- **Bookings inside `travel`.** `travel` would also handle places and deleted users. We could not deploy it without touching bookings.
- **Payments inside `booking`.** Payments have secret keys, webhooks and external providers. Keeping them apart limits the damage if one service is attacked.
- **One shared database.** Joins are easier, but services could not deploy or migrate on their own.

## Consequences

- Each service deploys, scales and migrates on its own. Replicas and failover are in ADR-003.
- Creating a booking needs `travel` to be up. A circuit breaker returns a clear error when it is not (ADR-003, ADR-020).
- Deletes across services are not instant. They finish shortly after, when the event is handled (ADR-005).
- New features (for example search) come as new services. These six do not change.
