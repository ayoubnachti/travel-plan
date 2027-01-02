# ADR-021: Container images and Compose layout

- **Status:** Accepted (amended 2026-12-10 in TP-25: images and Compose file on the server; amended 2027-01-01 in TP-109: 512M and heap 60% on the server)
- **Date:** 2026-12-02
- **Deciders:** Ayoub (sign-off), Youssef

## Context

The brief asks for Docker to package every service. All backend services are Spring Boot apps built the same way. Each one runs with two replicas on a server with limited memory (ADR-003).

The containers are hardened: read-only, non-root, no capabilities (ADR-017). So the image must work under these rules. A fresh clone must also start with one command.

## Decision

### One shared Dockerfile

All backend services use one file: `backend/Dockerfile`, with `backend/Dockerfile.dockerignore`. The build context is the service folder:

```
docker build -f backend/Dockerfile backend/<service>
```

It has two stages:

1. **Build** (`eclipse-temurin` JDK image): builds the jar with the service's Maven wrapper, using a cache for downloads. Then it splits the jar into layers (`-Djarmode=tools extract --layers`).
2. **Runtime** (`eclipse-temurin` JRE image): copies the layers. Dependencies come first, so a code change only rebuilds the last layer.

At runtime:

- the app runs as user `app` (uid 10001), never root;
- the JVM uses at most 75% of the container's memory (`-XX:MaxRAMPercentage=75`);
- the JVM stops on an out-of-memory error (`-XX:+ExitOnOutOfMemoryError`), so Docker restarts it cleanly.

Image tags in `FROM` are written in full, with no build argument. This way Dependabot can update them (ADR-017). Versions are in ADR-006.

Tests do not run in the image build. CI runs them before (ADR-009).

### Compose at the repo root

- `compose.yaml`: the base file. It publishes no port. A shared block (`x-spring-service`) gives every Spring service the same hardening, memory limit and health check.
- `compose.dev.yaml`: for local use only. It publishes the gateway and the Eureka page on `127.0.0.1`.

Locally:

```
docker compose -f compose.yaml -f compose.dev.yaml up -d --wait
```

On the server, Ansible uses the base file with its own values (ADR-011).

**Amended in TP-25 (2026-12-10): images are built on the server, and the server has its own Compose file.**

- Ansible checks out one commit on the server and builds the images there with `docker compose build`. The tag is the commit. There is no image registry: one more service and its credentials were not worth it for one server.
- The server Compose file is a template in the Ansible `app` role, not the repo's `compose.yaml`. On the server the `data` and `edge` networks are made by other roles and must be external, and passwords come from files, not `.env`. The same hardening is written in both files.
- The `app` network has a fixed subnet, and each Spring service registers that address in Eureka. A service is on three networks; without this, Eureka could get an address the gateway can't reach.

Details and known limits: `docs/ops/deploy.md`.

**Amended in TP-109 (2027-01-01): 512M per Spring container on the server, heap 60%.**

- On the server, each Spring container gets 512M (`app_spring_memory`, was 384M). The JVM uses at most 60% of it (`-XX:MaxRAMPercentage=60`, was 75).
- Why: 75% of 384M is a 288M heap, which left only 96M for everything else Java needs (threads, classes, code cache, direct buffers). On 2027-01-01 at idle, `user`, `travel`, `booking` and `payment` sat at 93–96% of their 384M and `catalog` at 83% (`docs/ops/server-baseline.md`). Raising the limit alone would keep the same split. Now: about 307M heap and 205M for the rest.
- Dev stays at 384M in `compose.yaml`, because Docker Desktop has only 5.8 GiB. The percentage is in the shared image, so it applies in dev too: the dev heap goes from about 288M to about 230M. Dev has less heap than the server. Keep this in mind when you compare dev and server timings.

### Health check without curl

The JRE image has no `curl` or `wget`. The health check uses bash instead. It opens a TCP connection with `/dev/tcp`, calls `/actuator/health/readiness` and checks for `"status":"UP"`. A service only counts as healthy when it is ready to take traffic.

## Not adopted

- **One Dockerfile per service.** Six copies of the same file, which would drift apart.
- **Adding curl to the image.** A bigger image and one more tool an attacker could use.
- **Health check on the port only.** An open port does not mean the app is ready.
- **Compose files inside `backend/`.** The stack also includes the frontend, the databases and monitoring, so the root is the natural place.
- **A build argument for the base image version.** Dependabot cannot update it.

## Consequences

- A change to the Dockerfile applies to every service at once.
- No port is published by mistake on the server. Only the dev file publishes ports, and only on `127.0.0.1`.
- Every Spring container stays under its memory limit and restarts cleanly if it runs out.
- In Compose, a service that changes `deploy` (for example `replicas`) must repeat the memory limit. YAML anchors (`<<:`) do not merge nested keys.
