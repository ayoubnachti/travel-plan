# ADR-007: PostgreSQL layout

- **Status:** Accepted (amended 2026-12-18 in TP-38: no backups, payments, no circuit breaker; amended 2026-12-30 in TP-105: the payments table; see the end)
- **Date:** 2026-12-02
- **Deciders:** Ayoub (sign-off), Youssef

## Context

Four services store data in PostgreSQL: `user`, `travel`, `booking` and `payment` (ADR-002). Each one must own its data. The brief asks for cascading updates and deletes, and the audit asks us to explain the schema.

Everything runs on one shared server, so memory is limited.

## Decision

**One PostgreSQL server, one database per service.**

| Service | Database | Database user |
|---|---|---|
| `user` | `user_db` | `user_svc` |
| `travel` | `travel_db` | `travel_svc` |
| `booking` | `booking_db` | `booking_svc` |
| `payment` | `payment_db` | `payment_svc` |

Each database user can only use its own database. The passwords live in Vault (ADR-016).

How this is done (TP-27):

- Each user owns its database. `CONNECT` is removed from `PUBLIC` on every database, including `postgres` and `template1`.
- A script creates the users and databases: `scripts/postgres-provision-dev.sh` in dev, Ansible on the server. It reads the passwords from Vault. It can run on every deploy: it only creates what is missing and sets the passwords again.
- At the end it checks that each user can open its own database and is refused on another one.
- Services never use the `postgres` superuser.

**Flyway owns the schema.** Every change is a versioned SQL migration in the service's repo folder. Hibernate only checks the schema (`ddl-auto=validate`). It never changes it.

**Travel details are real tables.** A travel has four child tables: destinations, activities, accommodations and transports. Each has a foreign key to the travel with `ON DELETE CASCADE`. Deleting a travel deletes its details in the same transaction. The duration is a generated column, computed from the dates.

**Other rules in the schema:**

- `travel` uses optimistic locking, so two admins cannot overwrite each other's edits.
- `booking` locks the row that counts places left, so a travel cannot be overbooked.
- A payment method that has transactions cannot be deleted (`ON DELETE RESTRICT`). The API returns 409 (ADR-014).

**Backups, not replicas.** No replica in phase 1. A `pg_dump` runs every night, and a runbook explains how to restore it. The docs also explain how to add a replica later.

The database is only on the internal `data` network. It publishes no port (ADR-017).

## Not adopted

- **One PostgreSQL server per service.** Four servers use too much memory on a shared machine. Separate databases and users already keep the data apart.
- **A replica now.** It uses memory and setup time, and on one server it does not protect against the server going down.
- **Travel details as JSON in one column.** Simpler to write, but no foreign keys, no cascades and harder to query.
- **`ddl-auto=update`.** Hibernate would change the schema with no history and no review.

## Consequences

- Each service migrates its own database without touching the others.
- Cascades inside one service are done by the database. Cascades across services use events (ADR-005).
- If PostgreSQL goes down, every service that needs it fails. The circuit breaker returns a clear error (ADR-003).
- In the worst case we lose up to one day of data, back to the last nightly dump.

## Amendment (TP-38, 2026-12-18): what was built

- **No backups.** The nightly `pg_dump` and its restore runbook (#30) were cut. The data lives only in the `postgres-data` Docker volume on the server (`infra/ansible/roles/app/templates/compose.yaml.j2`). If that volume is lost, all data is lost. This replaces the consequence "we lose up to one day of data". Known risk.
- **Payments:** there is no transactions table. The `RESTRICT` rule is on `payment_method_references`, a stand-in that nothing in the app writes yet (ADR-022, `docs/schema.md`).
- **No circuit breaker** (ADR-003 amendment). What a request gets while PostgreSQL is down has not been measured.

## Amendment (TP-105, 2026-12-30): the payments table

- The `payments` table exists. It has the foreign key with `ON DELETE RESTRICT` to `payment_methods`. `payment_method_references` is dropped (`backend/payment/src/main/resources/db/migration/V2__payments.sql`). This replaces the "Payments" line of the TP-38 amendment above.
- `bookings.payment_id` has no foreign key: it is another database.
