# Data stores

PostgreSQL, Neo4j and RabbitMQ, as set up in TP-27. Schemas: [../schema.md](../schema.md).
Vault: [dev-vault.md](dev-vault.md).

## Explain it in the audit

1. **Three stores:** PostgreSQL 18.7 (one database per service), Neo4j 2026.10.2 Community and
   RabbitMQ 4.4.1. Each has a memory limit and its own Docker volume.
2. **Not reachable from outside.** All three are only on the internal `data` network: no internet,
   and the gateway is not on it. On the server no store publishes a port; admin UIs go through an
   SSH tunnel.
3. **One user per service.** In PostgreSQL each `<service>_svc` owns only its database, and `CONNECT`
   is removed from `PUBLIC`. In RabbitMQ each service user has rights only on the `travel-plan`
   vhost, and `guest` is deleted. Neo4j Community has no roles: one password.
4. **Passwords:** service passwords are in Vault (`secret/<service>/db`, `secret/<service>/rabbitmq`).
   On the server the admin passwords come from Vault too. The values in the dev `.env` are fake.
5. **Provisioning checks itself.** The scripts (dev) and Ansible (server) create only what is missing.
   At the end, each user must open its own database and be refused on the next one.
6. **Hardening:** non-root user, `cap_drop: ALL`, `no-new-privileges` and a memory limit for all three.
   PostgreSQL and RabbitMQ also have a read-only root filesystem. Neo4j can't (Exceptions below).
7. **No backups.** The nightly `pg_dump` (#30) was cut (ADR-007 amendment). Losing a volume loses its
   data.

## What runs

| Store | Image | Network | Memory limit | Data |
|---|---|---|---|---|
| PostgreSQL | `postgres:18.7` | `data` | 512M | volume `postgres-data` at `/var/lib/postgresql` |
| Neo4j | `neo4j:2026.10.2-community` | `data` | 1G (heap 256m, page cache 64m) | volumes `neo4j-data`, `neo4j-logs` |
| RabbitMQ | `rabbitmq:4.4.1-management` | `data` | 512M (watermark 256 MB) | volume `rabbitmq-data` |
| Elasticsearch (TP-101) | `docker.elastic.co/elasticsearch/elasticsearch:9.5.7` | `data` | 1G (heap 512m) | volume `elasticsearch-data` |

`data` is internal: no internet, and the gateway is not on it. Only the services and
Vault share it (ADR-017).

Notes:

- PostgreSQL 18 images keep data under `/var/lib/postgresql` (in `18/docker`), not
  `/var/lib/postgresql/data` as before 18. A volume on the old path would be lost on
  every re-creation.
- RabbitMQ stores data under its node name `rabbit@<hostname>`. `hostname: rabbitmq`
  keeps the name, and the data, the same when the container is re-created.
- RabbitMQ does not reliably see the container memory limit, so
  `rabbitmq/conf.d/30-travel-plan.conf` sets an absolute watermark.
- Elasticsearch (phase 2, TP-101) is one node (`discovery.type=single-node`) with security on and no
  TLS: transport is bound to `127.0.0.1`, so no node-to-node traffic and no "transport TLS"
  bootstrap check, and HTTP is plain inside the internal `data` network. Anonymous requests get 401.
  `node.store.allow_mmap=false`, so it doesn't need the host's `vm.max_map_count`. Machine learning is
  off (unused). `dev-up.sh` starts it with the other stores, before the Spring containers: booting
  it at the same time as them made some miss their health check window on a 4-CPU Docker Desktop.
  It needs no provisioning, and `catalog` does not depend on it.
  No port in dev either; query it from inside the container
  (`dc exec elasticsearch curl -u elastic http://127.0.0.1:9200`).

## Users and passwords

| Store | Admin user | Service users | Passwords |
|---|---|---|---|
| PostgreSQL | `postgres` (superuser) | `user_svc`, `travel_svc`, `booking_svc`, `payment_svc` | admin: `.env`; services: Vault `secret/<service>/db` |
| Neo4j | `neo4j` | none (Community has no roles); `catalog` uses `neo4j` | `.env` (`NEO4J_PASSWORD`); `catalog`: Vault `secret/catalog/neo4j` |
| RabbitMQ | `admin` (management UI) | `user_svc`, `travel_svc`, `booking_svc`, `catalog_svc` | admin: `.env`; services: Vault `secret/<service>/rabbitmq` |
| Elasticsearch | `elastic` (built-in) | none: `catalog` uses `elastic` (ADR-006 amendment, TP-101) | `.env` (`ELASTIC_PASSWORD`); `catalog`: Vault `secret/catalog/elasticsearch` |

In dev, all values in `.env` are fake. On the server, every password comes from Vault.

## Provisioning

`./scripts/dev-up.sh` starts the three stores and waits until they are healthy. Then it
runs one script per store. Each script can run again at any time: it only creates what
is missing and sets the passwords again. Passwords go in on stdin or through
environment variables, never on a command line.

| Script | What it does | What it checks at the end |
|---|---|---|
| `postgres-provision-dev.sh` | one database per service, owned by `<service>_svc`; `CONNECT` removed from `PUBLIC` everywhere | each user opens its own database and is refused on the next one |
| `neo4j-schema-dev.sh` | applies `neo4j/constraints.cypher` | exactly 8 uniqueness constraints exist |
| `rabbitmq-provision-dev.sh` | vhost `travel-plan`, `admin` user, one user per service, deletes `guest` | each service user logs in, has no tags (no UI) and rights only on `travel-plan`; `guest` is gone |

RabbitMQ service users get only the rights they need on the `travel-plan` vhost
(configure / write / read, as regexes). Same values in dev (`service_rights` in the script)
and on the server (`app_rabbitmq_permissions` in the Ansible `app` role):

| User | Configure | Write | Read | Why |
|---|---|---|---|---|
| `booking_svc` (TP-18, TP-16, TP-102) | `travel.events`, `user.events`, `booking.*` | `booking.*` | `travel.events`, `user.events`, `booking.*` | declares `travel.events` and `user.events` (same arguments as their owners), its queues `booking.travel-deleted`, `booking.travel-saved`, and `booking.user-deleted`, the dead-letter exchange `booking.dlx` and the two `.dlq` queues; binding a queue needs write on the queue and read on the exchange |
| `travel_svc` (TP-17) | `travel.events` | `travel.events` | nothing | declares `travel.events` (same arguments as `booking`) and publishes to it ([travel-events.md](../travel-events.md)) |
| `user_svc` (TP-16) | `user.events` | `user.events` | nothing | declares `user.events` (same arguments as `booking`) and publishes to it ([user-events.md](../user-events.md)) |
| `catalog_svc` (TP-101, TP-104, TP-107) | `travel.events`, `user.events`, `booking.events`, `catalog.*` | `catalog.*` | `travel.events`, `user.events`, `booking.events`, `catalog.*` | declares all three durable topic exchanges with the same arguments as their publishers, plus the search queues, independent graph queues (`catalog.graph-*`), `catalog.dlx` and their DLQs; binds its queues to all three event exchanges |
Known limit: `configure` on an exchange also lets its users delete it (`travel.events`: `travel_svc`,
`booking_svc`, `catalog_svc`; `user.events`: `user_svc`, `booking_svc`, `catalog_svc`;
`booking.events`: `booking_svc`, `catalog_svc`).
No service ever does; it is the price of declaring them in any start order.

The RabbitMQ image allows `guest/guest` from the network (`loopback_users.guest = false`
in its default config). Our config sets it back to `true`, and the script deletes `guest`.
Check: `curl -u guest:guest http://127.0.0.1:15672/api/whoami` returns 401.

On the server, Ansible does the same work (TP-23+). **Run the app Ansible provisioning before phase 2
goes live** so catalog's RabbitMQ rights and the expanded Neo4j constraints are installed before its
graph consumers start.

## Connecting in dev

```bash
dc() { docker compose -f compose.yaml -f compose.dev.yaml "$@"; }
```

| Store | From your machine | From the command line |
|---|---|---|
| PostgreSQL | `127.0.0.1:5432` (DBeaver, IntelliJ) | `dc exec postgres psql -U postgres` |
| Neo4j | http://127.0.0.1:7474, connect to `bolt://127.0.0.1:7687` | `dc exec neo4j cypher-shell -u neo4j` |
| RabbitMQ | http://127.0.0.1:15672, user `admin` | `dc exec rabbitmq rabbitmqctl list_users` |

In the Neo4j Browser, use `bolt://127.0.0.1:7687`, not the default `neo4j://localhost`.
On Windows, `localhost` can resolve to `::1`, and our ports listen on IPv4 only.

RabbitMQ's AMQP port (5672) is not published in dev. Only the UI is.

Why the dev ports work: `data` is internal, and Docker cannot forward a published port
into a container whose only network is internal. `compose.dev.yaml` adds the stores that
publish a port to a second, normal network, `devhost`. This is dev only (ADR-017).

## Hardening

All three run with:

- the image's own non-root user (`postgres`, uid 7474 `neo4j`, uid 999 `rabbitmq`);
- `cap_drop: ALL`;
- `no-new-privileges`;
- a memory limit;
- no published port in `compose.yaml`.

PostgreSQL and RabbitMQ also have a read-only root filesystem, with tmpfs for the
paths they write to (`/var/run/postgresql`, `/tmp`, `/var/log/rabbitmq`).

### Exceptions

| Store | Rule not applied | Why |
|---|---|---|
| Neo4j | read-only root filesystem | The image's entrypoint (`docker-entrypoint.sh` in 2026.10.2) writes settings from the environment into `conf/neo4j.conf` on every start. A read-only root breaks the start. A tmpfs on `conf/` would hide the default config files. |
| Neo4j | users with limited rights | Community edition has no roles. Protection is the internal network and one password. |
| Elasticsearch | read-only root filesystem | The entrypoint writes the keystore (with `ELASTIC_PASSWORD`) and config under `/usr/share/elasticsearch/config` on start. Runs as the image's uid 1000 with `cap_drop: ALL` and `no-new-privileges`. |
| Elasticsearch | a user per service | `catalog` uses the built-in `elastic` user (ADR-006 amendment, TP-101). |

## Memory (measured in dev, 2026-12-06, idle)

| Container | Used | Limit |
|---|---|---|
| PostgreSQL | 30–80 MiB | 512M |
| Neo4j | 610–660 MiB | 1G |
| RabbitMQ | 112–118 MiB | 512M |
| Vault (dev) | 37 MiB | 256M |
| 10 Spring containers | 180–225 MiB each | 384M each |
| **Whole dev stack** | **about 3.0 GiB** | |

Neo4j got 1G, not 768M: at 768M it idled at 76%, and the schema script starts
`cypher-shell` (a second JVM) inside the same container.

Startup: `./scripts/dev-up.sh` took 2 min 13 s from a fresh clone with images already
built.

## Dev vs server

| | Dev | Server |
|---|---|---|
| Ports | `127.0.0.1` via `devhost` | none; admin UIs through an SSH tunnel to the container (see below) |
| Admin passwords | `.env` (fake) | Vault |
| Provisioning | `scripts/*-dev.sh` from `dev-up.sh` | Ansible (TP-23+) |
| Backups | none | none: the nightly `pg_dump` (#30) was cut (ADR-007 amendment) |

## Admin UIs on the server (SSH tunnel)

On the server no data store publishes a port. To open an admin UI (RabbitMQ, Neo4j Browser,
Vault), tunnel from your laptop to the container's IP through Tailscale SSH.

1. On the server, find the container's IP:
   ```bash
   docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}} {{end}}' <container>
   ```
2. On your laptop (Git Bash needs `MSYS_NO_PATHCONV=1`, or it rewrites `host:port`):
   ```bash
   MSYS_NO_PATHCONV=1 ssh -N -L 15672:<container IP>:15672 ubuntu@oci-demo
   ```
3. Open `http://127.0.0.1:15672`. Stop the tunnel with Ctrl+C.

This works although `data` is an internal network. Checked on the server in TP-23 (2026-12-07):
the server has an address on the network's bridge and can reach the containers. Docker's
`DOCKER-INTERNAL` rules only drop traffic that comes from another network or leaves to one.
Test: `caddy:2.11.7-alpine` on a throwaway `--internal` network answered 200 from the server
and through the tunnel from a laptop.
