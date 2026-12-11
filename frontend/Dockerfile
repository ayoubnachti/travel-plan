# syntax=docker/dockerfile:1
# The admin dashboard as a static site (TP-25 follow-up, ADR-019). Built on the server by the
# Ansible app role, like the backend images. Build context: frontend/
#   docker build -t travel-plan/web:dev frontend

# ---- build: the same Node version as CI (ADR-006) ----
FROM node:26.14.0-trixie-slim AS build
WORKDIR /src
COPY package.json package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund
COPY . .
RUN npm run build

# ---- runtime: Caddy serves the files (same pinned image as the shared Caddy, ADR-006) ----
FROM caddy:2.11.9-alpine
COPY Caddyfile /etc/caddy/Caddyfile
# Fail the build, not the deploy, if the config is wrong.
RUN caddy validate --config /etc/caddy/Caddyfile --adapter caddyfile
COPY --from=build /src/dist/admin-dashboard/browser/ /srv/
# Non-root: port 8080 needs no capability. Compose adds read-only, cap_drop ALL, tmpfs.
USER 10001:10001
